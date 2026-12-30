use std::collections::HashSet;

use reqwest::Method;
use serde_json::{json, Map, Value};
use tauri::State;

use crate::api::{url_encode_component, ApiState};
use crate::models::{
    AccountLibraryResponse, AlbumListResponse, ArtistListResponse, IpcError, LibraryPinItem,
    LyricCandidateRef, LyricsResponse, PlayEventInput, PlaylistDeleteResponse,
    PlaylistDetailResponse, PlaylistListResponse, PlaylistMutationResponse, RandomTracksResponse,
    SourceListResponse, StringOrVec, ToggleFavoriteResponse, UnifiedArtist, UnifiedTrack,
};

fn require_non_empty<'a>(value: &'a str, field_name: &str) -> Result<&'a str, IpcError> {
    let trimmed = value.trim();
    if trimmed.is_empty() {
        Err(IpcError::new(
            "INVALID_REQUEST",
            format!("{field_name} is required"),
        ))
    } else {
        Ok(trimmed)
    }
}

fn build_query(params: Vec<String>, base_path: &str) -> String {
    if params.is_empty() {
        base_path.to_string()
    } else {
        format!("{base_path}?{}", params.join("&"))
    }
}

fn parse_lyrics_value(val: Value) -> Result<LyricsResponse, IpcError> {
    let target = val.get("lyrics").cloned().unwrap_or(val);
    serde_json::from_value::<LyricsResponse>(target)
        .map_err(|e| IpcError::new("INVALID_RESPONSE", format!("Failed parsing lyrics response: {e}")))
}

fn normalize_pin_item_json(item: &LibraryPinItem) -> Result<Value, IpcError> {
    let kind = require_non_empty(&item.kind, "item.kind")?;
    let id = require_non_empty(&item.id, "item.id")?;
    if !matches!(kind, "artist" | "album") {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "item.kind must be 'artist' or 'album'",
        ));
    }
    let mut obj = Map::new();
    obj.insert("kind".to_string(), Value::String(kind.to_string()));
    obj.insert("id".to_string(), Value::String(id.to_string()));
    // Artist groups (art_grp_*) must omit `source`
    if !id.starts_with("art_grp_") {
        if let Some(src) = item.source.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            obj.insert("source".to_string(), Value::String(src.to_string()));
        }
    }
    Ok(Value::Object(obj))
}

pub(crate) fn window_dedupe_queue_ids(
    ids: &[String],
    active_track_id: &str,
    anchor_index: Option<u32>,
    max_len: usize,
) -> (Vec<String>, u32) {
    let active = active_track_id.trim();
    if max_len == 0 {
        return (Vec::new(), 0);
    }

    let cleaned: Vec<String> = ids
        .iter()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .map(String::from)
        .collect();

    let anchor = anchor_index
        .map(|i| i as usize)
        .filter(|&i| i < cleaned.len())
        .or_else(|| cleaned.iter().position(|id| id == active))
        .unwrap_or(0);

    let start = if cleaned.len() <= max_len {
        0
    } else {
        anchor
            .saturating_sub(max_len / 2)
            .min(cleaned.len() - max_len)
    };

    let mut seen = HashSet::new();
    let mut out = Vec::with_capacity(cleaned.len().min(max_len));
    for id in cleaned.iter().skip(start) {
        if seen.insert(id.clone()) {
            out.push(id.clone());
            if out.len() >= max_len {
                break;
            }
        }
    }

    if !active.is_empty() && !seen.contains(active) {
        if out.len() >= max_len {
            out.pop();
        }
        out.insert(0, active.to_string());
    }

    let resolved_idx = out
        .iter()
        .position(|id| id == active)
        .unwrap_or(0) as u32;
    (out, resolved_idx)
}

async fn find_favorite_playlist_id(state: &ApiState) -> Result<String, IpcError> {
    let (list, _) = state
        .send_json::<PlaylistListResponse>(Method::GET, "/api/account/playlists", None, false)
        .await?;
    list.playlists
        .into_iter()
        .find(|p| p.kind == "favorite")
        .map(|p| p.id)
        .ok_or_else(|| IpcError::new("NOT_FOUND", "Favorite playlist not found"))
}

// ============================================================================
// 2.1 Sources, Random Tracks & Personal Library Pin
// ============================================================================

#[tauri::command]
pub async fn api_list_sources(state: State<'_, ApiState>) -> Result<SourceListResponse, IpcError> {
    let (data, _) = state
        .send_json::<SourceListResponse>(Method::GET, "/api/sources", None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_random_tracks(
    state: State<'_, ApiState>,
    limit: Option<u32>,
    exclude: Option<StringOrVec>,
) -> Result<RandomTracksResponse, IpcError> {
    let mut params = Vec::new();
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(ex) = exclude.and_then(|v| v.into_comma_joined()) {
        params.push(format!("exclude={}", url_encode_component(&ex)));
    }
    let path = build_query(params, "/api/tracks/random");
    let (data, _) = state
        .send_json::<RandomTracksResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_library(
    state: State<'_, ApiState>,
) -> Result<AccountLibraryResponse, IpcError> {
    let (data, _) = state
        .send_json::<AccountLibraryResponse>(Method::GET, "/api/account/library", None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_toggle_library_pin(
    state: State<'_, ApiState>,
    action: String,
    item: LibraryPinItem,
) -> Result<AccountLibraryResponse, IpcError> {
    let act = action.trim();
    if !matches!(act, "add" | "remove") {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "action must be 'add' or 'remove'",
        ));
    }
    let item_json = normalize_pin_item_json(&item)?;
    let body = json!({
        "action": act,
        "item": item_json,
    });
    let (data, _) = state
        .send_json::<AccountLibraryResponse>(Method::PUT, "/api/account/library", Some(body), false)
        .await?;
    Ok(data)
}

// ============================================================================
// 2.2 Favorites (backed by built-in `kind === "favorite"` playlist)
// ============================================================================

#[tauri::command]
pub async fn api_list_favorites(
    state: State<'_, ApiState>,
) -> Result<PlaylistDetailResponse, IpcError> {
    let fav_id = find_favorite_playlist_id(&state).await?;
    let path = format!("/api/account/playlists/{}", url_encode_component(&fav_id));
    let (data, _) = state
        .send_json::<PlaylistDetailResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_toggle_favorite(
    state: State<'_, ApiState>,
    track_id: String,
    favorite: Option<bool>,
) -> Result<ToggleFavoriteResponse, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    let fav_id = find_favorite_playlist_id(&state).await?;
    let detail_path = format!("/api/account/playlists/{}", url_encode_component(&fav_id));
    let items_path = format!("{detail_path}/items");

    let (detail, _) = state
        .send_json::<PlaylistDetailResponse>(Method::GET, &detail_path, None, false)
        .await?;

    let is_currently_fav = detail.playlist.tracks.iter().any(|t| t.id == tid);
    let target_fav = favorite.unwrap_or(!is_currently_fav);
    let method = if target_fav {
        Method::POST
    } else {
        Method::DELETE
    };

    let body = json!({
        "trackIds": [tid],
        "expectedRevision": detail.playlist.revision,
    });

    let mutation_res = state
        .send_json::<PlaylistMutationResponse>(method.clone(), &items_path, Some(body), false)
        .await;

    let (mutation, _) = match mutation_res {
        Ok(res) => res,
        Err(err) if err.status == Some(409) => {
            // Re-read latest revision once and retry
            let (fresh_detail, _) = state
                .send_json::<PlaylistDetailResponse>(Method::GET, &detail_path, None, false)
                .await?;
            let retry_body = json!({
                "trackIds": [tid],
                "expectedRevision": fresh_detail.playlist.revision,
            });
            state
                .send_json::<PlaylistMutationResponse>(method, &items_path, Some(retry_body), false)
                .await?
        }
        Err(err) => return Err(err),
    };

    Ok(ToggleFavoriteResponse {
        favorite: target_fav,
        playlist: mutation.playlist,
    })
}

// ============================================================================
// 2.3 Playlists
// ============================================================================

#[tauri::command]
pub async fn api_list_playlists(
    state: State<'_, ApiState>,
) -> Result<PlaylistListResponse, IpcError> {
    let (data, _) = state
        .send_json::<PlaylistListResponse>(Method::GET, "/api/account/playlists", None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_playlist(
    state: State<'_, ApiState>,
    id: String,
) -> Result<PlaylistDetailResponse, IpcError> {
    let pid = require_non_empty(&id, "id")?;
    let path = format!("/api/account/playlists/{}", url_encode_component(pid));
    let (data, _) = state
        .send_json::<PlaylistDetailResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_create_playlist(
    state: State<'_, ApiState>,
    name: String,
    description: Option<String>,
    track_ids: Option<Vec<String>>,
    idempotency_key: Option<String>,
) -> Result<PlaylistMutationResponse, IpcError> {
    let trimmed_name = require_non_empty(&name, "name")?;
    let mut body = Map::new();
    body.insert("name".to_string(), Value::String(trimmed_name.to_string()));
    if let Some(desc) = description {
        body.insert("description".to_string(), Value::String(desc));
    }
    if let Some(ids) = track_ids {
        body.insert("trackIds".to_string(), json!(ids));
    }
    if let Some(key) = idempotency_key.filter(|s| !s.trim().is_empty()) {
        body.insert("idempotencyKey".to_string(), Value::String(key));
    }

    let (data, _) = state
        .send_json::<PlaylistMutationResponse>(
            Method::POST,
            "/api/account/playlists",
            Some(Value::Object(body)),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_update_playlist(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
    name: Option<String>,
    description: Option<String>,
) -> Result<PlaylistMutationResponse, IpcError> {
    let pid = require_non_empty(&id, "id")?;
    let mut body = Map::new();
    body.insert("expectedRevision".to_string(), json!(expected_revision));
    if let Some(n) = name {
        body.insert("name".to_string(), Value::String(n));
    }
    if let Some(d) = description {
        body.insert("description".to_string(), Value::String(d));
    }

    let path = format!("/api/account/playlists/{}", url_encode_component(pid));
    let (data, _) = state
        .send_json::<PlaylistMutationResponse>(
            Method::PATCH,
            &path,
            Some(Value::Object(body)),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_delete_playlist(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
) -> Result<PlaylistDeleteResponse, IpcError> {
    let pid = require_non_empty(&id, "id")?;
    let path = format!("/api/account/playlists/{}", url_encode_component(pid));
    let body = json!({ "expectedRevision": expected_revision });
    let (data, _) = state
        .send_json::<PlaylistDeleteResponse>(Method::DELETE, &path, Some(body), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_add_playlist_tracks(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
    track_ids: Vec<String>,
) -> Result<PlaylistMutationResponse, IpcError> {
    let pid = require_non_empty(&id, "id")?;
    if track_ids.is_empty() || track_ids.len() > 100 {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "trackIds must contain between 1 and 100 track IDs",
        ));
    }
    let path = format!("/api/account/playlists/{}/items", url_encode_component(pid));
    let body = json!({
        "expectedRevision": expected_revision,
        "trackIds": track_ids,
    });
    let (data, _) = state
        .send_json::<PlaylistMutationResponse>(Method::POST, &path, Some(body), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_remove_playlist_tracks(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
    track_ids: Vec<String>,
) -> Result<PlaylistMutationResponse, IpcError> {
    let pid = require_non_empty(&id, "id")?;
    if track_ids.is_empty() {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "trackIds must not be empty",
        ));
    }
    let path = format!("/api/account/playlists/{}/items", url_encode_component(pid));
    let body = json!({
        "expectedRevision": expected_revision,
        "trackIds": track_ids,
    });
    let (data, _) = state
        .send_json::<PlaylistMutationResponse>(Method::DELETE, &path, Some(body), false)
        .await?;
    Ok(data)
}

// ============================================================================
// 2.4 Artists / Artist Groups / Albums
// ============================================================================

#[tauri::command]
pub async fn api_list_artists(
    state: State<'_, ApiState>,
    limit: Option<u32>,
    cursor: Option<String>,
    language: Option<String>,
    source: Option<String>,
) -> Result<ArtistListResponse, IpcError> {
    let mut params = Vec::new();
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(c) = cursor.filter(|s| !s.is_empty()) {
        params.push(format!("cursor={}", url_encode_component(&c)));
    }
    if let Some(lang) = language.filter(|s| !s.is_empty()) {
        params.push(format!("language={}", url_encode_component(&lang)));
    }
    if let Some(src) = source.filter(|s| !s.is_empty()) {
        params.push(format!("source={}", url_encode_component(&src)));
    }
    let path = build_query(params, "/api/artists");
    let (data, _) = state
        .send_json::<ArtistListResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_artist(
    state: State<'_, ApiState>,
    id: String,
    limit: Option<u32>,
    cursor: Option<String>,
    source: Option<String>,
    visit: Option<bool>,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&id, "id")?;
    let mut params = Vec::new();
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(c) = cursor.filter(|s| !s.is_empty()) {
        params.push(format!("cursor={}", url_encode_component(&c)));
    }
    if let Some(src) = source.filter(|s| !s.is_empty()) {
        params.push(format!("source={}", url_encode_component(&src)));
    }
    let is_visit = visit.unwrap_or(false);
    if is_visit {
        params.push("visit=1".to_string());
    }

    let base_path = format!("/api/artists/{}", url_encode_component(aid));
    let path = build_query(params, &base_path);
    // When visit=1, include Origin + X-Requested-With: FlareTune to trigger auto photo completion
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, is_visit)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_resolve_artist(
    state: State<'_, ApiState>,
    name: String,
) -> Result<Option<UnifiedArtist>, IpcError> {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    let path = format!("/api/artists/resolve?name={}", url_encode_component(trimmed));
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    match data.get("artist") {
        Some(val) if !val.is_null() => serde_json::from_value::<UnifiedArtist>(val.clone())
            .map(Some)
            .map_err(|e| IpcError::new("PARSE_ERROR", format!("Failed parsing artist resolve response: {e}"))),
        _ => Ok(None),
    }
}

#[tauri::command]
pub async fn api_list_albums(
    state: State<'_, ApiState>,
    limit: Option<u32>,
    cursor: Option<String>,
    language: Option<String>,
    source: Option<String>,
    artist: Option<String>,
) -> Result<AlbumListResponse, IpcError> {
    let mut params = Vec::new();
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(c) = cursor.filter(|s| !s.is_empty()) {
        params.push(format!("cursor={}", url_encode_component(&c)));
    }
    if let Some(lang) = language.filter(|s| !s.is_empty()) {
        params.push(format!("language={}", url_encode_component(&lang)));
    }
    if let Some(src) = source.filter(|s| !s.is_empty()) {
        params.push(format!("source={}", url_encode_component(&src)));
    }
    if let Some(art) = artist.filter(|s| !s.is_empty()) {
        params.push(format!("artist={}", url_encode_component(&art)));
    }
    let path = build_query(params, "/api/albums");
    let (data, _) = state
        .send_json::<AlbumListResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_album(
    state: State<'_, ApiState>,
    id: String,
    limit: Option<u32>,
    cursor: Option<String>,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&id, "id")?;
    let mut params = Vec::new();
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(c) = cursor.filter(|s| !s.is_empty()) {
        params.push(format!("cursor={}", url_encode_component(&c)));
    }
    let base_path = format!("/api/albums/{}", url_encode_component(aid));
    let path = build_query(params, &base_path);
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_list_artist_groups(state: State<'_, ApiState>) -> Result<Value, IpcError> {
    let (data, _) = state
        .send_json::<Value>(Method::GET, "/api/artist-groups", None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_search_artist_group_candidates(
    state: State<'_, ApiState>,
    q: Option<String>,
    online: Option<bool>,
) -> Result<Value, IpcError> {
    let mut params = Vec::new();
    if let Some(query) = q.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        params.push(format!("q={}", url_encode_component(&query)));
    }
    if online.unwrap_or(true) {
        params.push("online=1".to_string());
    }
    let path = build_query(params, "/api/artist-groups/candidates");
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_create_artist_group(
    state: State<'_, ApiState>,
    expected_revision: u64,
    member_ids: Vec<String>,
    name: Option<String>,
    aliases: Option<Vec<String>>,
) -> Result<Value, IpcError> {
    if member_ids.len() < 2 {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "Creating an artist group requires at least 2 memberIds",
        ));
    }
    let mut body = Map::new();
    body.insert("expectedRevision".to_string(), json!(expected_revision));
    body.insert("memberIds".to_string(), json!(member_ids));
    if let Some(n) = name.filter(|s| !s.trim().is_empty()) {
        body.insert("name".to_string(), Value::String(n));
    }
    if let Some(al) = aliases {
        body.insert("aliases".to_string(), json!(al));
    }
    let (data, _) = state
        .send_json::<Value>(
            Method::POST,
            "/api/artist-groups",
            Some(Value::Object(body)),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_update_artist_group(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
    name: Option<String>,
    aliases: Option<Vec<String>>,
) -> Result<Value, IpcError> {
    let gid = require_non_empty(&id, "id")?;
    let mut body = Map::new();
    body.insert("expectedRevision".to_string(), json!(expected_revision));
    if let Some(n) = name {
        body.insert("name".to_string(), Value::String(n));
    }
    if let Some(al) = aliases {
        body.insert("aliases".to_string(), json!(al));
    }
    let path = format!("/api/artist-groups/{}", url_encode_component(gid));
    let (data, _) = state
        .send_json::<Value>(Method::PATCH, &path, Some(Value::Object(body)), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_add_artist_group_member(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
    artist_id: String,
) -> Result<Value, IpcError> {
    let gid = require_non_empty(&id, "id")?;
    let aid = require_non_empty(&artist_id, "artistId")?;
    let path = format!("/api/artist-groups/{}/members", url_encode_component(gid));
    let body = json!({
        "expectedRevision": expected_revision,
        "artistId": aid,
    });
    let (data, _) = state
        .send_json::<Value>(Method::POST, &path, Some(body), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_remove_artist_group_member(
    state: State<'_, ApiState>,
    id: String,
    artist_id: String,
    expected_revision: u64,
) -> Result<Value, IpcError> {
    let gid = require_non_empty(&id, "id")?;
    let aid = require_non_empty(&artist_id, "artistId")?;
    let path = format!(
        "/api/artist-groups/{}/members/{}",
        url_encode_component(gid),
        url_encode_component(aid)
    );
    let body = json!({ "expectedRevision": expected_revision });
    let (data, _) = state
        .send_json::<Value>(Method::DELETE, &path, Some(body), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_dissolve_artist_group(
    state: State<'_, ApiState>,
    id: String,
    expected_revision: u64,
) -> Result<Value, IpcError> {
    let gid = require_non_empty(&id, "id")?;
    let path = format!("/api/artist-groups/{}", url_encode_component(gid));
    let body = json!({ "expectedRevision": expected_revision });
    let (data, _) = state
        .send_json::<Value>(Method::DELETE, &path, Some(body), false)
        .await?;
    Ok(data)
}

// ============================================================================
// 2.5 Admit / Record Listen / History / Playback Checkpoint / Preferences
// ============================================================================

#[tauri::command]
pub async fn api_admit_track(
    state: State<'_, ApiState>,
    track_id: String,
) -> Result<Value, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    // Strictly single key `trackId`
    let body = json!({ "trackId": tid });
    let (data, _) = state
        .send_json::<Value>(Method::POST, "/api/tracks/admit", Some(body), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_record_listen(
    state: State<'_, ApiState>,
    events: Vec<PlayEventInput>,
) -> Result<Value, IpcError> {
    if events.is_empty() {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "events must not be empty",
        ));
    }
    let body = json!({ "events": events });
    let (data, _) = state
        .send_json::<Value>(Method::POST, "/api/account/play-events", Some(body), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_play_stats(
    state: State<'_, ApiState>,
    limit: Option<u32>,
) -> Result<Value, IpcError> {
    let limit_val = limit.unwrap_or(50).clamp(1, 100);
    let path = format!("/api/account/play-events?limit={limit_val}");
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_history(state: State<'_, ApiState>) -> Result<Value, IpcError> {
    let (data, _) = state
        .send_json::<Value>(Method::GET, "/api/account/history", None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_clear_history(
    state: State<'_, ApiState>,
    expected_revision: u64,
    kind: String,
    ids: Option<Vec<String>>,
) -> Result<Value, IpcError> {
    let k = require_non_empty(&kind, "kind")?;
    let mut body = Map::new();
    body.insert("expectedRevision".to_string(), json!(expected_revision));
    body.insert("kind".to_string(), Value::String(k.to_string()));
    if let Some(id_list) = ids {
        body.insert("ids".to_string(), json!(id_list));
    }
    let (data, _) = state
        .send_json::<Value>(
            Method::DELETE,
            "/api/account/history",
            Some(Value::Object(body)),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_checkpoint(
    state: State<'_, ApiState>,
    summary: Option<bool>,
) -> Result<Value, IpcError> {
    let path = if summary.unwrap_or(false) {
        "/api/account/playback-checkpoint?summary=1"
    } else {
        "/api/account/playback-checkpoint"
    };
    let (data, _) = state
        .send_json::<Value>(Method::GET, path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_save_checkpoint(
    state: State<'_, ApiState>,
    clear: Option<bool>,
    track_id: Option<String>,
    position_sec: Option<f64>,
    queue_track_ids: Option<Vec<String>>,
    queue_index: Option<u32>,
    device_id: Option<String>,
    device_label: Option<String>,
) -> Result<Value, IpcError> {
    if clear.unwrap_or(false) {
        let (data, _) = state
            .send_json::<Value>(
                Method::DELETE,
                "/api/account/playback-checkpoint",
                Some(json!({})),
                false,
            )
            .await?;
        return Ok(data);
    }

    let tid = track_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| IpcError::new("INVALID_REQUEST", "trackId is required unless clear=true"))?;

    let pos = position_sec.unwrap_or(0.0);
    let safe_pos = if pos.is_finite() && pos >= 0.0 { pos } else { 0.0 };
    let raw_ids = queue_track_ids.unwrap_or_default();
    let (queue_ids, resolved_index) = window_dedupe_queue_ids(&raw_ids, tid, queue_index, 50);

    let mut body = Map::new();
    body.insert("trackId".to_string(), Value::String(tid.to_string()));
    body.insert("positionSec".to_string(), json!(safe_pos));
    body.insert("queueTrackIds".to_string(), json!(queue_ids));
    body.insert("queueIndex".to_string(), json!(resolved_index));
    if let Some(did) = device_id.filter(|s| !s.trim().is_empty()) {
        body.insert("deviceId".to_string(), Value::String(did));
    }
    if let Some(dl) = device_label.filter(|s| !s.trim().is_empty()) {
        body.insert("deviceLabel".to_string(), Value::String(dl));
    }

    let (data, _) = state
        .send_json::<Value>(
            Method::PUT,
            "/api/account/playback-checkpoint",
            Some(Value::Object(body)),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_preferences(state: State<'_, ApiState>) -> Result<Value, IpcError> {
    let (data, _) = state
        .send_json::<Value>(
            Method::GET,
            "/api/account/listening-preferences",
            None,
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_save_preferences(
    state: State<'_, ApiState>,
    song_click_action: Option<String>,
    show_lyric_interludes: Option<bool>,
) -> Result<Value, IpcError> {
    // Server `freshProfile.js` strictly enforces `Object.entries(body).length === 1` per PATCH.
    let mut patches: Vec<Value> = Vec::new();
    if let Some(action) = song_click_action {
        let trimmed = action.trim();
        if !matches!(trimmed, "insert" | "replace") {
            return Err(IpcError::new(
                "INVALID_REQUEST",
                "songClickAction must be 'insert' or 'replace'",
            ));
        }
        patches.push(json!({ "songClickAction": trimmed }));
    }
    if let Some(show) = show_lyric_interludes {
        patches.push(json!({ "showLyricInterludes": show }));
    }
    if patches.is_empty() {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "Provide at least one preference field to update",
        ));
    }

    let mut merged = Map::new();
    for patch_body in patches {
        let (data, _) = state
            .send_json::<Value>(
                Method::PATCH,
                "/api/account/listening-preferences",
                Some(patch_body),
                false,
            )
            .await?;
        if let Value::Object(map) = data {
            for (k, v) in map {
                merged.insert(k, v);
            }
        }
    }
    Ok(Value::Object(merged))
}

// ============================================================================
// 2.6 Lyrics Workbench & Admin Track Edit
// ============================================================================

#[tauri::command]
pub async fn api_get_lyrics_workspace(
    state: State<'_, ApiState>,
    track_id: String,
) -> Result<Value, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    let path = format!("/api/tracks/{}/lyrics/workspace", url_encode_component(tid));
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_search_lyrics(
    state: State<'_, ApiState>,
    track_id: String,
    title: Option<String>,
    artist: Option<String>,
    source: Option<String>,
) -> Result<Value, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    let mut params = Vec::new();
    if let Some(t) = title.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        params.push(format!("title={}", url_encode_component(&t)));
    }
    if let Some(a) = artist.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        params.push(format!("artist={}", url_encode_component(&a)));
    }
    let src = source
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "all".to_string());
    params.push(format!("source={}", url_encode_component(&src)));

    let base_path = format!("/api/tracks/{}/lyrics/candidates", url_encode_component(tid));
    let path = build_query(params, &base_path);
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_preview_lyrics(
    state: State<'_, ApiState>,
    track_id: String,
    candidates: Vec<LyricCandidateRef>,
    search_title: Option<String>,
    search_artist: Option<String>,
) -> Result<Value, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    if candidates.is_empty() || candidates.len() > 4 {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "candidates must contain between 1 and 4 entries",
        ));
    }
    let mut body = Map::new();
    body.insert("candidates".to_string(), json!(candidates));
    if let Some(t) = search_title.filter(|s| !s.trim().is_empty()) {
        body.insert("searchTitle".to_string(), Value::String(t));
    }
    if let Some(a) = search_artist.filter(|s| !s.trim().is_empty()) {
        body.insert("searchArtist".to_string(), Value::String(a));
    }
    let path = format!(
        "/api/tracks/{}/lyrics/candidates/inspect",
        url_encode_component(tid)
    );
    let (data, _) = state
        .send_json::<Value>(Method::POST, &path, Some(Value::Object(body)), false)
        .await?;
    Ok(data)
}

#[tauri::command]
#[allow(clippy::too_many_arguments)]
pub async fn api_apply_lyrics(
    state: State<'_, ApiState>,
    track_id: String,
    expected_revision: u64,
    recording_version: String,
    etag: Option<String>,
    source: String,
    provider_lyric_id: String,
    search_title: Option<String>,
    search_artist: Option<String>,
) -> Result<LyricsResponse, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    let src = require_non_empty(&source, "source")?;
    let plid = require_non_empty(&provider_lyric_id, "providerLyricId")?;

    let mut body = Map::new();
    body.insert("expectedRevision".to_string(), json!(expected_revision));
    body.insert("recordingVersion".to_string(), Value::String(recording_version));
    // etag can be null on first apply; always include the key explicitly
    body.insert(
        "etag".to_string(),
        etag.map(Value::String).unwrap_or(Value::Null),
    );
    body.insert("source".to_string(), Value::String(src.to_string()));
    body.insert("providerLyricId".to_string(), Value::String(plid.to_string()));
    if let Some(t) = search_title.filter(|s| !s.trim().is_empty()) {
        body.insert("searchTitle".to_string(), Value::String(t));
    }
    if let Some(a) = search_artist.filter(|s| !s.trim().is_empty()) {
        body.insert("searchArtist".to_string(), Value::String(a));
    }

    let path = format!(
        "/api/tracks/{}/lyrics/candidates/apply",
        url_encode_component(tid)
    );
    let (val, _) = state
        .send_json::<Value>(Method::POST, &path, Some(Value::Object(body)), false)
        .await?;
    parse_lyrics_value(val)
}

#[tauri::command]
pub async fn api_rescrape_lyrics(
    state: State<'_, ApiState>,
    track_id: String,
    expected_revision: u64,
    recording_version: String,
    etag: Option<String>,
) -> Result<LyricsResponse, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    let body = json!({
        "expectedRevision": expected_revision,
        "recordingVersion": recording_version,
        "etag": etag,
    });
    let path = format!("/api/tracks/{}/lyrics/rescrape", url_encode_component(tid));
    let (val, _) = state
        .send_json::<Value>(Method::POST, &path, Some(body), false)
        .await?;
    parse_lyrics_value(val)
}

#[tauri::command]
pub async fn api_save_lyrics_offset(
    state: State<'_, ApiState>,
    track_id: String,
    delta_ms: i64,
    etag: Option<String>,
) -> Result<LyricsResponse, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    if !(-5000..=5000).contains(&delta_ms) {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "deltaMs must be within -5000..=5000",
        ));
    }
    let body = json!({
        "deltaMs": delta_ms,
        "etag": etag,
    });
    let path = format!("/api/tracks/{}/lyrics", url_encode_component(tid));
    let (val, _) = state
        .send_json::<Value>(Method::PUT, &path, Some(body), false)
        .await?;
    parse_lyrics_value(val)
}

#[tauri::command]
#[allow(clippy::too_many_arguments)]
pub async fn api_update_track(
    state: State<'_, ApiState>,
    id: Option<String>,
    track_id: Option<String>,
    expected_updated_at: String,
    title: Option<String>,
    language: Option<String>,
    update_language: Option<bool>,
    artist: Option<String>,
    artist_ids: Option<Vec<String>>,
    artist_credits: Option<Vec<Value>>,
    album: Option<String>,
    album_id: Option<String>,
    update_album_id: Option<bool>,
    cover_ref: Option<String>,
    update_cover_ref: Option<bool>,
) -> Result<UnifiedTrack, IpcError> {
    let raw_id = id.or(track_id).unwrap_or_default();
    let tid = require_non_empty(&raw_id, "id")?;
    let expected = require_non_empty(&expected_updated_at, "expectedUpdatedAt")?;

    let mut body = Map::new();
    body.insert("expectedUpdatedAt".to_string(), Value::String(expected.to_string()));
    if let Some(t) = title {
        body.insert("title".to_string(), Value::String(t));
    }
    if update_language == Some(true) {
        let lang = language
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        body.insert(
            "language".to_string(),
            lang.map(Value::String).unwrap_or(Value::Null),
        );
    } else if let Some(l) = language {
        body.insert("language".to_string(), Value::String(l));
    }
    if let Some(credits) = artist_credits {
        body.insert("artistCredits".to_string(), Value::Array(credits));
    } else if let Some(aids) = artist_ids {
        body.insert("artistIds".to_string(), json!(aids));
    } else if let Some(a) = artist {
        body.insert("artist".to_string(), Value::String(a));
    }
    if update_album_id == Some(true) {
        let aid = album_id
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        body.insert(
            "albumId".to_string(),
            aid.map(Value::String).unwrap_or(Value::Null),
        );
    } else if let Some(alid) = album_id {
        body.insert("albumId".to_string(), Value::String(alid));
    } else if let Some(al) = album {
        body.insert("album".to_string(), Value::String(al));
    }
    if update_cover_ref == Some(true) {
        let cr = cover_ref
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        body.insert(
            "coverRef".to_string(),
            cr.map(Value::String).unwrap_or(Value::Null),
        );
    } else if let Some(cr) = cover_ref {
        body.insert("coverRef".to_string(), Value::String(cr));
    }

    let path = format!("/api/admin/catalog/tracks/{}", url_encode_component(tid));
    let (val, _) = state
        .send_json::<Value>(Method::PUT, &path, Some(Value::Object(body)), false)
        .await?;
    let track_val = val.get("track").cloned().unwrap_or(val);
    serde_json::from_value::<UnifiedTrack>(track_val)
        .map_err(|e| IpcError::new("INVALID_RESPONSE", format!("Failed parsing updated track: {e}")))
}

fn validate_image_upload(bytes: &[u8], mime_type: &str) -> Result<(&'static str, &'static str), IpcError> {
    if bytes.is_empty() || bytes.len() > 10 * 1024 * 1024 {
        return Err(IpcError::new(
            "IMAGE_SIZE_INVALID",
            "Cover image must be between 1 byte and 10 MB",
        ));
    }
    match mime_type.trim().to_ascii_lowercase().as_str() {
        "image/jpeg" | "image/jpg" => Ok(("jpg", "image/jpeg")),
        "image/png" => Ok(("png", "image/png")),
        "image/webp" => Ok(("webp", "image/webp")),
        _ => Err(IpcError::new(
            "IMAGE_TYPE_UNSUPPORTED",
            "Only JPG, PNG or WebP images are supported",
        )),
    }
}

fn next_hex_media_id() -> String {
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::time::{SystemTime, UNIX_EPOCH};
    static COUNTER: AtomicU64 = AtomicU64::new(1);
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or(0);
    let seq = COUNTER.fetch_add(1, Ordering::Relaxed);
    let mixed = nanos ^ (seq.wrapping_mul(0x9E37_79B9_7F4A_7C15));
    format!("{mixed:016x}")
}

#[tauri::command]
pub async fn api_get_catalog_track(
    state: State<'_, ApiState>,
    track_id: String,
) -> Result<Value, IpcError> {
    let tid = require_non_empty(&track_id, "trackId")?;
    let path = format!("/api/admin/catalog/tracks/{}", url_encode_component(tid));
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_search_local_catalog_artists(
    state: State<'_, ApiState>,
    query: Option<String>,
) -> Result<Value, IpcError> {
    let mut params = vec![
        "source=local".to_string(),
        "limit=40".to_string(),
        "offset=0".to_string(),
    ];
    if let Some(q) = query.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        params.push(format!("q={}", url_encode_component(&q)));
    }
    let path = build_query(params, "/api/admin/catalog/artists");
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_search_local_catalog_albums(
    state: State<'_, ApiState>,
    query: Option<String>,
) -> Result<Value, IpcError> {
    let mut params = vec![
        "source=local".to_string(),
        "limit=40".to_string(),
        "offset=0".to_string(),
    ];
    if let Some(q) = query.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        params.push(format!("q={}", url_encode_component(&q)));
    }
    let path = build_query(params, "/api/admin/catalog/albums");
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_create_local_catalog_artist(
    state: State<'_, ApiState>,
    name: String,
) -> Result<Value, IpcError> {
    let clean = require_non_empty(&name, "name")?;
    let (data, _) = state
        .send_json::<Value>(
            Method::POST,
            "/api/admin/catalog/artists",
            Some(json!({ "name": clean })),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_create_local_catalog_album(
    state: State<'_, ApiState>,
    title: String,
    artist_id: Option<String>,
) -> Result<Value, IpcError> {
    let clean = require_non_empty(&title, "title")?;
    let mut body = Map::new();
    body.insert("title".to_string(), Value::String(clean.to_string()));
    if let Some(aid) = artist_id.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        body.insert("artistId".to_string(), Value::String(aid));
    }
    let (data, _) = state
        .send_json::<Value>(
            Method::POST,
            "/api/admin/catalog/albums",
            Some(Value::Object(body)),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_upload_catalog_cover(
    state: State<'_, ApiState>,
    bytes: Vec<u8>,
    mime_type: String,
) -> Result<Value, IpcError> {
    let (ext, content_type) = validate_image_upload(&bytes, &mime_type)?;
    let hex_id = next_hex_media_id();
    let path = format!("/api/admin/catalog/media/cover/{hex_id}.{ext}");
    let (data, _) = state
        .send_binary::<Value>(Method::PUT, &path, bytes, content_type)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_catalog_artist(
    state: State<'_, ApiState>,
    artist_id: String,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let path = format!("/api/admin/catalog/artists/{}", url_encode_component(aid));
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_update_catalog_artist_name(
    state: State<'_, ApiState>,
    artist_id: String,
    display_name: String,
    expected_updated_at: String,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let expected = require_non_empty(&expected_updated_at, "expectedUpdatedAt")?;
    let path = format!("/api/admin/catalog/artists/{}", url_encode_component(aid));
    let (data, _) = state
        .send_json::<Value>(
            Method::PATCH,
            &path,
            Some(json!({
                "displayName": display_name.trim(),
                "expectedUpdatedAt": expected,
            })),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_get_artist_photo_workspace(
    state: State<'_, ApiState>,
    artist_id: String,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let path = format!("/api/artists/{}/photos", url_encode_component(aid));
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_search_artist_photo_candidates(
    state: State<'_, ApiState>,
    artist_id: String,
    query: Option<String>,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let mut body = Map::new();
    if let Some(q) = query.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        body.insert("query".to_string(), Value::String(q));
    }
    let path = format!("/api/artists/{}/photos/candidates", url_encode_component(aid));
    let (data, _) = state
        .send_json::<Value>(Method::POST, &path, Some(Value::Object(body)), false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_auto_artist_photo(
    state: State<'_, ApiState>,
    artist_id: String,
    expected_revision: u64,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let path = format!("/api/artists/{}/photos/automatic", url_encode_component(aid));
    let (data, _) = state
        .send_json::<Value>(
            Method::POST,
            &path,
            Some(json!({ "expectedRevision": expected_revision })),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_select_artist_photo(
    state: State<'_, ApiState>,
    artist_id: String,
    expected_revision: u64,
    candidate: Value,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let path = format!("/api/artists/{}/photos", url_encode_component(aid));
    let (data, _) = state
        .send_json::<Value>(
            Method::PUT,
            &path,
            Some(json!({
                "expectedRevision": expected_revision,
                "candidate": candidate,
            })),
            false,
        )
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_list_lyric_sources(
    state: State<'_, ApiState>,
    track_id: Option<String>,
) -> Result<Value, IpcError> {
    let mut params = Vec::new();
    if let Some(tid) = track_id.map(|s| s.trim().to_string()).filter(|s| !s.is_empty()) {
        params.push(format!("trackId={}", url_encode_component(&tid)));
    }
    let path = build_query(params, "/api/lyrics/sources");
    let (data, _) = state
        .send_json::<Value>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_upload_artist_photo(
    state: State<'_, ApiState>,
    artist_id: String,
    expected_revision: u64,
    bytes: Vec<u8>,
    mime_type: String,
) -> Result<Value, IpcError> {
    let aid = require_non_empty(&artist_id, "artistId")?;
    let (_, content_type) = validate_image_upload(&bytes, &mime_type)?;
    let path = format!(
        "/api/artists/{}/photos/upload?expectedRevision={expected_revision}",
        url_encode_component(aid)
    );
    let (data, _) = state
        .send_binary::<Value>(Method::PUT, &path, bytes, content_type)
        .await?;
    Ok(data)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pin_item_omits_source_for_artist_group() {
        let group_item = LibraryPinItem {
            kind: "artist".to_string(),
            id: "art_grp_123".to_string(),
            source: Some("youtube".to_string()),
        };
        let val = normalize_pin_item_json(&group_item).unwrap();
        assert_eq!(val["kind"], "artist");
        assert_eq!(val["id"], "art_grp_123");
        assert!(val.get("source").is_none());

        let member_item = LibraryPinItem {
            kind: "artist".to_string(),
            id: "art_yt_456".to_string(),
            source: Some("youtube".to_string()),
        };
        let val2 = normalize_pin_item_json(&member_item).unwrap();
        assert_eq!(val2["source"], "youtube");
    }

    #[test]
    fn dedupes_and_windows_queue_track_ids_around_active_index() {
        let mut ids: Vec<String> = (0..120).map(|i| format!("trk_{i}")).collect();
        ids.insert(3, "trk_0".to_string());
        ids.insert(5, "   ".to_string());

        // Head case
        let (head, head_idx) = window_dedupe_queue_ids(&ids, "trk_0", Some(0), 50);
        assert_eq!(head.len(), 50);
        assert_eq!(head[0], "trk_0");
        assert_eq!(head_idx, 0);

        // Deep queue case: active track at index 80 must be inside the 50-item centered window
        let clean_ids: Vec<String> = (0..120).map(|i| format!("trk_{i}")).collect();
        let (win, win_idx) = window_dedupe_queue_ids(&clean_ids, "trk_80", Some(80), 50);
        assert_eq!(win.len(), 50);
        assert_eq!(win[0], "trk_55");
        assert_eq!(win[win_idx as usize], "trk_80");
        assert_eq!(win_idx, 25);

        // Active track missing from queue must still be included at index 0
        let (forced, forced_idx) = window_dedupe_queue_ids(&clean_ids, "trk_external", Some(10), 50);
        assert_eq!(forced.len(), 50);
        assert_eq!(forced[0], "trk_external");
        assert_eq!(forced_idx, 0);
    }

    #[test]
    fn string_or_vec_joins_exclude_ids() {
        let single: StringOrVec = serde_json::from_str("\"a,b\"").unwrap();
        assert_eq!(single.into_comma_joined().as_deref(), Some("a,b"));

        let list: StringOrVec = serde_json::from_str("[\"trk_1\", \"\", \" trk_2 \"]").unwrap();
        assert_eq!(list.into_comma_joined().as_deref(), Some("trk_1,trk_2"));
    }

    #[test]
    fn deserializes_numeric_and_string_updated_at_for_library_and_playlists() {
        let lib: AccountLibraryResponse = serde_json::from_value(json!({
            "revision": 3,
            "updatedAt": 1735470000000_u64,
            "items": []
        }))
        .unwrap();
        assert_eq!(lib.revision, 3);
        assert_eq!(lib.updated_at, Some(json!(1735470000000_u64)));

        let list: PlaylistListResponse = serde_json::from_value(json!({
            "playlists": [{
                "id": "pl_fav",
                "kind": "favorite",
                "name": "我的收藏",
                "revision": 2,
                "songCount": 1,
                "createdAt": 1735460000000_u64,
                "updatedAt": 0
            }]
        }))
        .unwrap();
        assert_eq!(list.playlists[0].updated_at, Some(json!(0)));

        let detail: PlaylistDetailResponse = serde_json::from_value(json!({
            "playlist": {
                "id": "pl_1",
                "kind": "normal",
                "name": "Test",
                "revision": 5,
                "songCount": 0,
                "updatedAt": 1735471234567_u64,
                "tracks": []
            }
        }))
        .unwrap();
        assert_eq!(detail.playlist.updated_at, Some(json!(1735471234567_u64)));
    }
}
