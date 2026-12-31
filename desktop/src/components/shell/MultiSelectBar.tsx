import { useT } from '../../i18n';
import { CheckSquare, ListPlus, Play, Plus, Square, Trash2, X } from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import { isTrackPlayable } from '../../lib/media';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';

export function MultiSelectBar() {
  const translate = useT();
  const active = useNavStore((s) => s.multiSelectActive);
  const selectedIds = useNavStore((s) => s.selectedTrackIds);
  const selectedMap = useNavStore((s) => s.selectedTracksMap);
  const ctx = useNavStore((s) => s.multiSelectContext);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);
  const selectableTracks = useNavStore((s) => s.selectableTracks);
  const selectAllTracks = useNavStore((s) => s.selectAllTracks);
  const allSelected =
    selectableTracks.length > 0 &&
    selectableTracks.every((track) => selectedIds.includes(track.id));
  const openAddToPlaylist = useNavStore((s) => s.openAddToPlaylist);

  const playTrack = usePlayerStore((s) => s.playTrack);
  const playNextInQueue = usePlayerStore((s) => s.playNextInQueue);
  const addToQueue = usePlayerStore((s) => s.addToQueue);
  const removeTracksFromPlaylist = usePlaylistStore((s) => s.removeTracksFromPlaylist);
  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);

  const { mounted, exiting } = usePresence(active, 145);

  if (!mounted) return null;

  const selectedTracks = selectedIds
    .map((id) => selectedMap[id])
    .filter((t): t is NonNullable<typeof t> => Boolean(t));
  const playableTracks = selectedTracks.filter(isTrackPlayable);

  const canRemoveFromPlaylist =
    (ctx?.source === 'playlist' && Boolean(ctx.playlistId)) ||
    (ctx?.source === 'favorites' && Boolean(favoritePlaylistId));

  const handlePlaySelected = () => {
    if (playableTracks.length === 0) return;
    void playTrack(playableTracks[0], playableTracks);
    exitMultiSelect();
  };

  const handlePlayNext = () => {
    if (playableTracks.length === 0) return;
    playNextInQueue(playableTracks);
    exitMultiSelect();
  };

  const handleAddQueue = () => {
    if (playableTracks.length === 0) return;
    addToQueue(playableTracks);
    exitMultiSelect();
  };

  const handleAddPlaylist = () => {
    if (selectedTracks.length === 0) return;
    openAddToPlaylist(selectedTracks);
  };

  const handleDestructive = async () => {
    if (selectedIds.length === 0) return;
    if (ctx?.source === 'playlist' && ctx.playlistId) {
      await removeTracksFromPlaylist(ctx.playlistId, selectedIds);
    } else if (ctx?.source === 'favorites' && favoritePlaylistId) {
      await removeTracksFromPlaylist(favoritePlaylistId, selectedIds);
    }
    exitMultiSelect();
  };

  return (
    <div className="pointer-events-none absolute inset-x-0 bottom-4 z-30 flex justify-center px-4">
      <div
        className={`flex w-fit max-w-full items-center gap-2 rounded-2xl border border-ft-border-strong bg-ft-popover px-4 py-2 shadow-ft-popover backdrop-blur-xl ${
          exiting ? 'ft-bar-exit pointer-events-none' : 'ft-bar-enter pointer-events-auto'
        }`}
      >
      <span className="pr-1 text-ft-nav font-medium text-ft-secondary">
        
        {translate("已选 {p0} 项", { p0: selectedIds.length, count: selectedIds.length })}
      </span>

      <div className="h-4 w-px bg-ft-border" />

      <button
        type="button"
        disabled={playableTracks.length === 0}
        onClick={handlePlaySelected}
        className="flex items-center gap-1.5 rounded-lg bg-ft-accent px-3 py-1 text-ft-nav font-medium text-ft-accent-fg transition-opacity hover:bg-ft-accent-hover disabled:opacity-40"
      >
        <Play className="h-3.5 w-3.5 fill-current" />
        <span>{translate("播放")}</span>
      </button>

      <button
        type="button"
        disabled={playableTracks.length === 0}
        onClick={handlePlayNext}
        className="flex items-center gap-1.5 rounded-lg px-2.5 py-1 text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-40"
      >
        <ListPlus className="h-3.5 w-3.5" />
        <span>{translate("下一首播放")}</span>
      </button>

      <button
        type="button"
        disabled={playableTracks.length === 0}
        onClick={handleAddQueue}
        className="flex items-center gap-1.5 rounded-lg px-2.5 py-1 text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-40"
      >
        <ListPlus className="h-3.5 w-3.5" />
        <span>{translate("加入队列")}</span>
      </button>

      <button
        type="button"
        disabled={selectedTracks.length === 0}
        onClick={handleAddPlaylist}
        className="flex items-center gap-1.5 rounded-lg px-2.5 py-1 text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-40"
      >
        <Plus className="h-3.5 w-3.5" />
        <span>{translate("加入歌单")}</span>
      </button>

      {canRemoveFromPlaylist && (
        <button
          type="button"
          disabled={selectedIds.length === 0}
          onClick={() => void handleDestructive()}
          className="flex items-center gap-1.5 rounded-lg px-2.5 py-1 text-ft-nav text-ft-danger transition-colors hover:bg-ft-danger-bg disabled:opacity-40"
        >
          <Trash2 className="h-3.5 w-3.5" />
          <span>{ctx?.source === 'favorites' ? translate("取消收藏") : translate("移出歌单")}</span>
        </button>
      )}

      {selectableTracks.length > 0 && (
        <button
          type="button"
          onClick={() => selectAllTracks(allSelected ? [] : selectableTracks)}
          aria-label={allSelected ? translate("取消全选") : translate("全选")}
          title={allSelected ? translate("取消全选") : translate("全选")}
          className="flex items-center gap-1.5 rounded-full px-2.5 py-1.5 text-ft-nav text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
        >
          {allSelected ? <CheckSquare className="h-3.5 w-3.5" /> : <Square className="h-3.5 w-3.5" />}
          <span>{allSelected ? translate("取消全选") : translate("全选")}</span>
        </button>
      )}

      <button
        type="button"
        onClick={exitMultiSelect}
        title={translate("退出多选")}
        aria-label={translate("退出多选")}
        className="ml-1 flex h-7 w-7 items-center justify-center rounded-lg text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
      >
        <X className="h-4 w-4" />
      </button>
      </div>
    </div>
  );
}
