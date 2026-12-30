import React, { useEffect, useMemo, useState } from 'react';
import {
  Check,
  ChevronRight,
  Copy,
  Disc3,
  Edit3,
  Hash,
  Loader2,
  Music,
  User,
  X,
} from 'lucide-react';
import { usePresence, useRetainedValue } from '../../hooks/usePresence';
import { apiUpdateTrack, normalizeIpcError } from '../../lib/ipc';
import {
  formatFileSize,
  formatTime,
  formatTrackInfoForCopy,
  getSourceFullName,
  LANGUAGE_PILLS,
  resolveMediaUrl,
} from '../../lib/media';
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { resolveAndOpenArtist } from '../../lib/menuBuilders';
import type { UnifiedTrack } from '../../types/ipc';

export interface TrackInfoDialogProps {
  track: UnifiedTrack | null;
  onClose: () => void;
  onTrackUpdated?: (track: UnifiedTrack) => void;
}

const EDIT_LANGUAGE_OPTIONS = LANGUAGE_PILLS.filter((p) => p.value !== '');

function getLanguageLabel(lang: string | null | undefined): string {
  if (!lang) return '未标注';
  const found = LANGUAGE_PILLS.find((p) => p.value === lang);
  return found ? found.label : lang;
}

export const TrackInfoDialog: React.FC<TrackInfoDialogProps> = ({
  track,
  onClose,
  onTrackUpdated,
}) => {
  const user = useAuthStore((s) => s.user);
  const isAdmin = user?.role === 'admin';

  const openAlbum = useNavStore((s) => s.openAlbum);
  const syncPlayerTrack = usePlayerStore((s) => s.syncTrackMetadata);
  const syncLibraryTrack = useLibraryStore((s) => s.syncTrackMetadata);

  const [copiedKey, setCopiedKey] = useState<'info' | 'id' | null>(null);
  const [editing, setEditing] = useState(false);
  const [titleInput, setTitleInput] = useState('');
  const [artistInput, setArtistInput] = useState('');
  const [albumInput, setAlbumInput] = useState('');
  const [languageInput, setLanguageInput] = useState('');
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);

  useEffect(() => {
    if (!track) return;
    setEditing(false);
    setSaveError(null);
    setCopiedKey(null);
    setTitleInput(track.title || '');
    setArtistInput(track.artist || '');
    setAlbumInput(track.album || '');
    setLanguageInput(track.language || '');
  }, [track]);

  useEffect(() => {
    if (!track) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !saving) {
        onClose();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [track, saving, onClose]);

  const open = track !== null;
  const { mounted, exiting } = usePresence(open, 145);
  const displayTrack = useRetainedValue(track);

  const artistRefs = useMemo(() => {
    if (!displayTrack) return [];
    const isUnknown = (name: string) =>
      !name || name === '未知歌手' || name === '未知艺术家';
    if (displayTrack.artists && displayTrack.artists.length > 0) {
      const normalized = displayTrack.artists
        .map((ref) => ({
          id: ref.id || (displayTrack.artists!.length === 1 ? displayTrack.artistId ?? '' : ''),
          name: (ref.name || '').trim(),
          source: ref.source || displayTrack.source,
        }))
        .filter((ref) => !isUnknown(ref.name));
      if (normalized.length > 0) return normalized;
    }
    const fallbackName = (displayTrack.artist || '').trim();
    if (!isUnknown(fallbackName)) {
      return [{ id: displayTrack.artistId ?? '', name: fallbackName, source: displayTrack.source }];
    }
    return [];
  }, [displayTrack]);

  if (!mounted || !displayTrack) return null;

  const activeTrack = displayTrack;
  const coverUrl = resolveMediaUrl(activeTrack.coverUrl);

  const copyText = async (text: string, key: 'info' | 'id') => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedKey(key);
      window.setTimeout(() => setCopiedKey((prev) => (prev === key ? null : prev)), 1800);
    } catch {
      // ignore clipboard errors
    }
  };

  const handleCopyInfo = () => {
    void copyText(formatTrackInfoForCopy(activeTrack), 'info');
  };

  const handleCopyId = () => {
    void copyText(activeTrack.id, 'id');
  };

  const handleJumpArtist = (target: { id?: string | null; name?: string | null; source?: string | null }) => {
    onClose();
    void resolveAndOpenArtist(target);
  };

  const handleJumpAlbum = (albumId: string) => {
    onClose();
    useNavStore.getState().setQueueDrawerOpen(false);
    usePlayerStore.getState().setStageOpen(false);
    openAlbum(albumId);
  };

  const handleSaveEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmedTitle = titleInput.trim();
    if (!trimmedTitle) {
      setSaveError('歌曲标题不能为空');
      return;
    }
    setSaving(true);
    setSaveError(null);
    try {
      const updated = await apiUpdateTrack({
        id: activeTrack.id,
        expectedUpdatedAt: activeTrack.updatedAt ?? '',
        title: trimmedTitle,
        artist: artistInput.trim() || undefined,
        album: albumInput.trim() || undefined,
        language: languageInput || null,
      });
      syncPlayerTrack(updated);
      syncLibraryTrack(updated);
      onTrackUpdated?.(updated);
      setEditing(false);
    } catch (err) {
      setSaveError(normalizeIpcError(err).message || '保存歌曲信息失败');
    } finally {
      setSaving(false);
    }
  };

  const replayGainSummary =
    activeTrack.trackGainDb != null || activeTrack.trackPeak != null
      ? `${activeTrack.trackGainDb != null ? `${activeTrack.trackGainDb > 0 ? '+' : ''}${activeTrack.trackGainDb.toFixed(2)} dB` : '—'} / 峰值 ${
          activeTrack.trackPeak != null ? activeTrack.trackPeak.toFixed(4) : '—'
        }`
      : '无 ReplayGain 数据';

  return (
    <div
      className={`fixed inset-0 z-[110] bg-black/65 backdrop-blur-sm flex items-center justify-center p-4 ${
        exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
      }`}
      onClick={() => !saving && onClose()}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="歌曲信息"
        onClick={(e) => e.stopPropagation()}
        className={`w-full max-w-lg max-h-[85vh] flex flex-col rounded-2xl bg-ft-popover border border-ft-border-strong shadow-ft-popover backdrop-blur-xl overflow-hidden text-ft-primary ${
          exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
        }`}
      >
        {/* Header */}
        <div className="shrink-0 px-5 py-4 flex items-center justify-between border-b border-ft-border">
          <h2 className="text-ft-section font-semibold text-ft-primary">
            {editing ? '编辑歌曲信息' : '歌曲信息'}
          </h2>
          <button
            type="button"
            disabled={saving}
            onClick={onClose}
            aria-label="关闭"
            className="h-8 w-8 rounded-full flex items-center justify-center text-ft-secondary hover:text-ft-primary hover:bg-ft-hover transition-colors"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Body */}
        <div className="flex-1 overflow-y-auto px-5 py-4">
          {!editing ? (
            <div className="space-y-4">
              {/* SECTION 1: Information Area (Design-Principles.md §7.4) */}
              <div className="flex items-center gap-3.5">
                <div className="w-14 h-14 rounded-xl overflow-hidden bg-ft-elevated shrink-0 border border-ft-border">
                  {coverUrl ? (
                    <img src={coverUrl} alt="" className="w-full h-full object-cover" />
                  ) : (
                    <div className="w-full h-full flex items-center justify-center text-ft-muted">
                      <Music className="w-6 h-6" />
                    </div>
                  )}
                </div>
                <div className="min-w-0 flex-1">
                  <h3 className="text-ft-body font-semibold text-ft-primary leading-snug break-words">
                    {activeTrack.displayTitle || activeTrack.title}
                  </h3>
                  <p className="text-ft-nav text-ft-secondary mt-0.5 truncate">{activeTrack.artist || '未知歌手'}</p>
                </div>
              </div>

              <dl className="space-y-3 text-ft-body">
                {/* Artists: Supports in-place jump for duet / collaborative artists */}
                <div className="flex items-start justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0 pt-1">歌手</dt>
                  <dd className="flex flex-wrap justify-end gap-1.5 min-w-0">
                    {artistRefs.length > 0 ? (
                      artistRefs.map((ref, idx) => (
                        <button
                          key={ref.id || `${ref.name}-${idx}`}
                          type="button"
                          onClick={() => handleJumpArtist(ref)}
                          className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-meta text-ft-primary transition-colors"
                        >
                          <User className="w-3 h-3 text-ft-secondary" />
                          <span className="max-w-[180px] truncate">{ref.name}</span>
                          <ChevronRight className="w-3 h-3 text-ft-secondary" />
                        </button>
                      ))
                    ) : (
                      <span className="text-ft-meta text-ft-primary">{activeTrack.artist || '未知歌手'}</span>
                    )}
                  </dd>
                </div>

                {/* Album: Clickable jump when albumId exists */}
                <div className="flex items-center justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0">专辑</dt>
                  <dd className="min-w-0 text-right">
                    {activeTrack.albumId ? (
                      <button
                        type="button"
                        onClick={() => handleJumpAlbum(activeTrack.albumId!)}
                        className="inline-flex items-center gap-1 text-ft-meta text-ft-primary hover:underline"
                      >
                        <Disc3 className="w-3.5 h-3.5 text-ft-secondary shrink-0" />
                        <span className="truncate max-w-[260px]">{activeTrack.album || '未知专辑'}</span>
                        <ChevronRight className="w-3.5 h-3.5 text-ft-secondary shrink-0" />
                      </button>
                    ) : (
                      <span className="text-ft-meta text-ft-primary">{activeTrack.album || '—'}</span>
                    )}
                  </dd>
                </div>

                {/* Source Full Name */}
                <div className="flex items-center justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0">曲库来源</dt>
                  <dd className="text-ft-meta text-ft-primary">{getSourceFullName(activeTrack.source)}</dd>
                </div>

                {/* Language */}
                <div className="flex items-center justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0">语种</dt>
                  <dd className="text-ft-meta text-ft-primary">{getLanguageLabel(activeTrack.language)}</dd>
                </div>

                {/* Audio Parameters */}
                <div className="flex items-center justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0">音频参数</dt>
                  <dd className="text-ft-meta text-ft-primary tabular-nums text-right">
                    {[
                      activeTrack.duration ? formatTime(activeTrack.duration) : null,
                      activeTrack.mimeType || (activeTrack.mediaType === 'audio' ? 'Audio' : 'Video'),
                      activeTrack.fileSize ? formatFileSize(activeTrack.fileSize) : null,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </dd>
                </div>

                {/* Track / Disc number if present */}
                {(activeTrack.trackNumber != null || activeTrack.discNumber != null) && (
                  <div className="flex items-center justify-between gap-4">
                    <dt className="text-ft-meta text-ft-secondary shrink-0">音轨序号</dt>
                    <dd className="text-ft-meta text-ft-primary tabular-nums">
                      {activeTrack.discNumber != null ? `Disc ${activeTrack.discNumber} · ` : ''}
                      {activeTrack.trackNumber != null ? `#${activeTrack.trackNumber}` : '—'}
                    </dd>
                  </div>
                )}

                {/* ReplayGain */}
                <div className="flex items-center justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0">ReplayGain</dt>
                  <dd className="text-ft-meta text-ft-primary tabular-nums">{replayGainSummary}</dd>
                </div>
              </dl>

              {/* DIVIDER */}
              <div className="h-px bg-ft-border" role="separator" />

              {/* SECTION 2: Action Area (Design-Principles.md §7.4) */}
              <div className="flex flex-col gap-1.5">
                <button
                  type="button"
                  onClick={handleCopyInfo}
                  className="w-full h-10 px-3.5 rounded-xl bg-ft-input hover:bg-ft-hover flex items-center justify-between text-ft-body text-ft-primary transition-colors"
                >
                  <span className="flex items-center gap-2.5">
                    <Copy className="w-4 h-4 text-ft-secondary" />
                    <span>复制歌曲信息</span>
                  </span>
                  {copiedKey === 'info' && (
                    <span className="text-ft-meta text-ft-secondary flex items-center gap-1">
                      <Check className="w-3.5 h-3.5" /> 已复制
                    </span>
                  )}
                </button>

                <button
                  type="button"
                  onClick={handleCopyId}
                  className="w-full h-10 px-3.5 rounded-xl bg-ft-input hover:bg-ft-hover flex items-center justify-between text-ft-body text-ft-primary transition-colors"
                >
                  <span className="flex items-center gap-2.5">
                    <Hash className="w-4 h-4 text-ft-secondary" />
                    <span>复制歌曲 ID</span>
                  </span>
                  <span className="text-ft-meta text-ft-muted font-mono truncate max-w-[170px]">
                    {copiedKey === 'id' ? '已复制' : activeTrack.id}
                  </span>
                </button>

                {isAdmin && (
                  <button
                    type="button"
                    onClick={() => {
                      setSaveError(null);
                      setEditing(true);
                    }}
                    className="w-full h-10 px-3.5 rounded-xl bg-ft-input hover:bg-ft-hover flex items-center justify-between text-ft-body text-ft-primary transition-colors"
                  >
                    <span className="flex items-center gap-2.5">
                      <Edit3 className="w-4 h-4 text-ft-secondary" />
                      <span>编辑歌曲信息</span>
                    </span>
                    <span className="text-ft-meta text-ft-muted">管理员</span>
                  </button>
                )}
              </div>
            </div>
          ) : (
            /* Admin Edit Track Form */
            <form onSubmit={handleSaveEdit} className="space-y-3.5">
              <div>
                <label className="block text-ft-meta text-ft-secondary mb-1.5">歌曲标题</label>
                <input
                  type="text"
                  value={titleInput}
                  onChange={(e) => setTitleInput(e.target.value)}
                  className="w-full h-10 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary focus:outline-none focus:border-ft-primary/40"
                  required
                />
              </div>

              <div>
                <label className="block text-ft-meta text-ft-secondary mb-1.5">歌手</label>
                <input
                  type="text"
                  value={artistInput}
                  onChange={(e) => setArtistInput(e.target.value)}
                  className="w-full h-10 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary focus:outline-none focus:border-ft-primary/40"
                />
              </div>

              <div>
                <label className="block text-ft-meta text-ft-secondary mb-1.5">专辑</label>
                <input
                  type="text"
                  value={albumInput}
                  onChange={(e) => setAlbumInput(e.target.value)}
                  className="w-full h-10 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary focus:outline-none focus:border-ft-primary/40"
                />
              </div>

              <div>
                <label className="block text-ft-meta text-ft-secondary mb-1.5">语种</label>
                <div className="flex flex-wrap gap-1.5" role="radiogroup" aria-label="语种">
                  <button
                    type="button"
                    role="radio"
                    aria-checked={languageInput === ''}
                    onClick={() => setLanguageInput('')}
                    className={`rounded-full px-3 py-1 text-ft-meta font-medium transition-colors ${
                      languageInput === ''
                        ? 'bg-ft-accent text-ft-accent-fg'
                        : 'border border-ft-border bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                    }`}
                  >
                    未标注
                  </button>
                  {EDIT_LANGUAGE_OPTIONS.map((opt) => {
                    const active = languageInput === opt.value;
                    return (
                      <button
                        key={opt.value}
                        type="button"
                        role="radio"
                        aria-checked={active}
                        onClick={() => setLanguageInput(opt.value)}
                        className={`rounded-full px-3 py-1 text-ft-meta font-medium transition-colors ${
                          active
                            ? 'bg-ft-accent text-ft-accent-fg'
                            : 'border border-ft-border bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                        }`}
                      >
                        {opt.label}
                      </button>
                    );
                  })}
                </div>
              </div>

              {saveError && <p className="text-ft-meta text-rose-500">{saveError}</p>}

              <div className="flex items-center justify-end gap-2 pt-2">
                <button
                  type="button"
                  disabled={saving}
                  onClick={() => setEditing(false)}
                  className="h-9 px-4 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-body text-ft-primary transition-colors"
                >
                  取消
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="h-9 px-5 rounded-full bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-body font-medium flex items-center gap-2 transition-colors disabled:opacity-50"
                >
                  {saving && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                  <span>保存修改</span>
                </button>
              </div>
            </form>
          )}
        </div>
      </div>
    </div>
  );
};

export default TrackInfoDialog;
