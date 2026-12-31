import { useT, type MessageKey } from '../../i18n';
import { GENERIC_ERROR_KEY } from '../../i18n/keys';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  Check,
  ExternalLink,
  ImagePlus,
  Loader2,
  Plus,
  Search,
  Sparkles,
  Trash2,
  UserMinus,
  UserPlus,
  Users,
  X,
} from 'lucide-react';
import { Modal } from '../common/Modal';
import {
  apiAddArtistGroupMember,
  apiAutoArtistPhoto,
  apiCreateArtistGroup,
  apiDissolveArtistGroup,
  apiGetArtistPhotoWorkspace,
  apiGetCatalogArtist,
  apiListArtistGroups,
  apiRemoveArtistGroupMember,
  apiSearchArtistGroupCandidates,
  apiSearchArtistPhotoCandidates,
  apiSelectArtistPhoto,
  apiUpdateArtistGroup,
  apiUpdateCatalogArtistName,
  apiUploadArtistPhoto,
  normalizeIpcError,
  openExternalUrl,
} from '../../lib/ipc';
import { getSourceFullName, resolveMediaUrl } from '../../lib/media';
import { useAuthStore } from '../../stores/authStore';
import { showToast } from '../../stores/toastStore';
import type {
  ArtistGroup,
  ArtistGroupCandidate,
  ArtistMemberRef,
  ArtistPhotoCandidate,
  ArtistPhotoWorkspace,
  CatalogArtistDetail,
} from '../../types/ipc';

export interface ArtistManageDialogProps {
  open: boolean;
  initialGroupId?: string | null;
  initialMember?: {
    id: string;
    name: string;
    source?: string;
    coverUrl?: string | null;
  } | null;
  onClose: () => void;
  onSaved?: (groupId: string | null) => void;
}

const MAX_PHOTO_DIM = 1600;
const ALLOWED_PHOTO_TYPES = new Set(['image/jpeg', 'image/jpg', 'image/png', 'image/webp']);

interface Notice {
  key: MessageKey;
  params?: Record<string, string | number>;
}

function errorNotice(err: unknown, fallback: MessageKey): Notice {
  const normalized = normalizeIpcError(err);
  return normalized.messageKey === GENERIC_ERROR_KEY
    ? { key: fallback }
    : { key: normalized.messageKey, params: normalized.params };
}

class PhotoValidationError extends Error {
  constructor(readonly messageKey: MessageKey) {
    super(messageKey);
  }
}

async function encodeFileToWebp(file: File): Promise<{ bytes: Uint8Array; mimeType: string }> {
  if (!ALLOWED_PHOTO_TYPES.has((file.type || 'image/jpeg').toLowerCase())) {
    throw new PhotoValidationError("仅支持 JPG、PNG 或 WebP 图片");
  }
  const url = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = () => reject(new PhotoValidationError("无法读取图片文件"));
      el.src = url;
    });
    const scale = Math.min(1, MAX_PHOTO_DIM / Math.max(img.naturalWidth || 1, img.naturalHeight || 1));
    const width = Math.max(1, Math.round((img.naturalWidth || 1) * scale));
    const height = Math.max(1, Math.round((img.naturalHeight || 1) * scale));
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new PhotoValidationError("无法初始化图片画布");
    ctx.drawImage(img, 0, 0, width, height);

    const blob = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob(resolve, 'image/webp', 0.88)
    );
    if (!blob) throw new PhotoValidationError("图片编码失败");
    const buf = await blob.arrayBuffer();
    return { bytes: new Uint8Array(buf), mimeType: 'image/webp' };
  } finally {
    URL.revokeObjectURL(url);
  }
}

export const ArtistManageDialog: React.FC<ArtistManageDialogProps> = ({
  open,
  initialGroupId = null,
  initialMember = null,
  onClose,
  onSaved,
}) => {
  const translate = useT();
  const user = useAuthStore((s) => s.user);
  const isAdmin = user?.role === 'admin';

  const [loading, setLoading] = useState(false);
  const [revision, setRevision] = useState(0);
  const [groups, setGroups] = useState<ArtistGroup[]>([]);
  const [activeGroupId, setActiveGroupId] = useState<string | null>(null);

  // Editable group profile fields
  const [nameInput, setNameInput] = useState('');
  const [aliases, setAliases] = useState<string[]>([]);
  const [aliasDraft, setAliasDraft] = useState('');

  // Single-source admin rename state (when NOT merged into a group)
  const [catalogArtist, setCatalogArtist] = useState<CatalogArtistDetail | null>(null);
  const [singleNameInput, setSingleNameInput] = useState('');

  // Fixed 16:9 artist photo workspace state
  const [photoWorkspace, setPhotoWorkspace] = useState<ArtistPhotoWorkspace | null>(null);
  const [photoBusy, setPhotoBusy] = useState(false);
  const [photoPickerOpen, setPhotoPickerOpen] = useState(false);
  const [photoQuery, setPhotoQuery] = useState('');
  const [photoCandidates, setPhotoCandidates] = useState<ArtistPhotoCandidate[]>([]);
  const [photoSearched, setPhotoSearched] = useState(false);
  const [previewCandidate, setPreviewCandidate] = useState<ArtistPhotoCandidate | null>(null);
  const photoFileInputRef = useRef<HTMLInputElement | null>(null);

  // Draft members when creating a brand new group (strictly requires >= 2)
  const [draftMembers, setDraftMembers] = useState<ArtistMemberRef[]>([]);

  // Manual candidate search (NEVER auto-fired on dialog open)
  const [searchQuery, setSearchQuery] = useState('');
  const [searching, setSearching] = useState(false);
  const [candidates, setCandidates] = useState<ArtistGroupCandidate[]>([]);
  const [hasSearched, setHasSearched] = useState(false);

  // Mutation busy & feedback states
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [dissolveConfirm, setDissolveConfirm] = useState(false);
  const [errorMsg, setErrorMsg] = useState<Notice | null>(null);
  const [noticeMsg, setNoticeMsg] = useState<Notice | null>(null);

  const activeGroup = useMemo(
    () => (activeGroupId ? groups.find((g) => g.id === activeGroupId) ?? null : null),
    [groups, activeGroupId]
  );

  const photoTargetId = activeGroup?.id ?? initialMember?.id ?? null;

  const syncFormFromGroup = useCallback((group: ArtistGroup | null, fallbackName = '') => {
    if (group) {
      setNameInput(group.name || '');
      setAliases(group.aliases ?? []);
    } else {
      setNameInput(fallbackName);
      setAliases([]);
    }
    setAliasDraft('');
    setDissolveConfirm(false);
  }, []);

  const loadPhotoWorkspace = useCallback(async (targetId: string | null) => {
    if (!targetId) {
      setPhotoWorkspace(null);
      return;
    }
    try {
      const ws = await apiGetArtistPhotoWorkspace(targetId);
      setPhotoWorkspace(ws);
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 404) {
        setPhotoWorkspace(null);
      }
    }
  }, []);

  const loadGroups = useCallback(
    async (preserveForm = false) => {
      setLoading(true);
      setErrorMsg(null);
      try {
        const res = await apiListArtistGroups();
        const nextGroups = res.groups ?? [];
        setRevision(res.revision ?? 0);
        setGroups(nextGroups);

        let matched: ArtistGroup | null = null;
        if (initialGroupId) {
          matched = nextGroups.find((g) => g.id === initialGroupId) ?? null;
        }
        if (!matched && initialMember) {
          matched =
            nextGroups.find((g) => g.members.some((m) => m.id === initialMember.id)) ?? null;
        }

        if (!preserveForm) {
          if (matched) {
            setActiveGroupId(matched.id);
            syncFormFromGroup(matched);
            setDraftMembers([]);
            setCatalogArtist(null);
            setSingleNameInput('');
          } else {
            setActiveGroupId(null);
            syncFormFromGroup(null, initialMember?.name ?? '');
            setDraftMembers(
              initialMember
                ? [
                    {
                      id: initialMember.id,
                      name: initialMember.name,
                      source: initialMember.source || 'local',
                      coverUrl: initialMember.coverUrl ?? null,
                    },
                  ]
                : []
            );
            if (isAdmin && initialMember?.id) {
              try {
                const detail = await apiGetCatalogArtist(initialMember.id);
                setCatalogArtist(detail);
                setSingleNameInput(detail.displayName?.trim() || detail.originalName || initialMember.name);
              } catch {
                setCatalogArtist(null);
                setSingleNameInput(initialMember.name);
              }
            } else {
              setCatalogArtist(null);
              setSingleNameInput(initialMember?.name ?? '');
            }
          }
          const targetId = matched?.id ?? initialMember?.id ?? null;
          setPhotoQuery(matched?.name || initialMember?.name || '');
          setPhotoCandidates([]);
          setPhotoSearched(false);
          setPreviewCandidate(null);
          setPhotoPickerOpen(false);
          await loadPhotoWorkspace(targetId);
        }
      } catch (err) {
        setErrorMsg(errorNotice(err, "加载歌手管理数据失败"));
      } finally {
        setLoading(false);
      }
    },
    [initialGroupId, initialMember, isAdmin, syncFormFromGroup, loadPhotoWorkspace]
  );

  useEffect(() => {
    if (!open) return;
    setSearchQuery('');
    setCandidates([]);
    setHasSearched(false);
    setNoticeMsg(null);
    setErrorMsg(null);
    setDissolveConfirm(false);
    void loadGroups(false);
  }, [open, loadGroups]);

  // --- Photo actions ---

  const handlePhotoError = async (err: unknown) => {
    const normalized = normalizeIpcError(err);
    if (normalized.code === 'CANDIDATE_EXPIRED') {
      setErrorMsg({ key: "候选写真已过期，已刷新状态，请重新搜索候选。" });
      setPhotoCandidates([]);
      setPreviewCandidate(null);
      setPhotoSearched(false);
      await loadPhotoWorkspace(photoTargetId);
    } else if (normalized.status === 409 || normalized.code === 'ARTIST_PHOTO_CHANGED') {
      setErrorMsg({ key: "歌手写真已被其他操作更新，已刷新最新状态。" });
      setPreviewCandidate(null);
      await loadPhotoWorkspace(photoTargetId);
    } else {
      setErrorMsg(errorNotice(err, "写真操作失败"));
    }
  };

  const handleAutoPhoto = async () => {
    if (!photoTargetId || !photoWorkspace || photoBusy) return;
    setPhotoBusy(true);
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const res = await apiAutoArtistPhoto(photoTargetId, photoWorkspace.revision);
      setPhotoWorkspace({
        revision: res.revision,
        managed: res.managed,
        photo: res.photo,
        mode: res.mode,
      });
      setPreviewCandidate(null);
      if (res.outcome === 'updated') {
        showToast('success', "已自动匹配并更新歌手写真");
        onSaved?.(activeGroup?.id ?? null);
      } else if (res.outcome === 'unchanged') {
        showToast('info', "当前已是最佳写真，未作更改");
      } else {
        showToast('info', "未找到合适的自动匹配写真，可尝试「刮削挑选」或手动上传");
      }
    } catch (err) {
      await handlePhotoError(err);
    } finally {
      setPhotoBusy(false);
    }
  };

  const handleSearchPhotoCandidates = async (e?: React.FormEvent) => {
    e?.preventDefault();
    if (!photoTargetId || photoBusy) return;
    setPhotoBusy(true);
    setErrorMsg(null);
    try {
      const list = await apiSearchArtistPhotoCandidates(photoTargetId, photoQuery);
      setPhotoCandidates(list);
      setPhotoSearched(true);
      setPreviewCandidate(null);
    } catch (err) {
      await handlePhotoError(err);
    } finally {
      setPhotoBusy(false);
    }
  };

  const handleConfirmPhotoCandidate = async () => {
    if (!photoTargetId || !photoWorkspace || !previewCandidate || photoBusy) return;
    setPhotoBusy(true);
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const updated = await apiSelectArtistPhoto(
        photoTargetId,
        photoWorkspace.revision,
        previewCandidate
      );
      setPhotoWorkspace(updated);
      setPreviewCandidate(null);
      setPhotoPickerOpen(false);
      showToast('success', "歌手写真已更新");
      onSaved?.(activeGroup?.id ?? null);
    } catch (err) {
      await handlePhotoError(err);
    } finally {
      setPhotoBusy(false);
    }
  };

  const handleUploadPhotoFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file || !photoTargetId || !photoWorkspace || photoBusy) return;
    setPhotoBusy(true);
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const encoded = await encodeFileToWebp(file);
      const updated = await apiUploadArtistPhoto(
        photoTargetId,
        photoWorkspace.revision,
        encoded.bytes,
        encoded.mimeType
      );
      setPhotoWorkspace(updated);
      setPreviewCandidate(null);
      showToast('success', "歌手写真已上传");
      onSaved?.(activeGroup?.id ?? null);
    } catch (err) {
      if (err instanceof PhotoValidationError) setErrorMsg({ key: err.messageKey });
      else await handlePhotoError(err);
    } finally {
      setPhotoBusy(false);
    }
  };

  // --- Member / Group actions ---

  const handleManualSearch = async (e?: React.FormEvent) => {
    e?.preventDefault();
    const q = searchQuery.trim();
    if (!q) return;
    setSearching(true);
    setErrorMsg(null);
    try {
      const res = await apiSearchArtistGroupCandidates({ q, online: true });
      setCandidates(res.candidates ?? []);
      if (typeof res.revision === 'number') {
        setRevision(res.revision);
      }
      setHasSearched(true);
    } catch (err) {
      setErrorMsg(errorNotice(err, "搜索候选歌手失败"));
    } finally {
      setSearching(false);
    }
  };

  const handleAddAlias = () => {
    const trimmed = aliasDraft.trim();
    if (!trimmed) return;
    if (!aliases.includes(trimmed)) {
      setAliases((prev) => [...prev, trimmed]);
    }
    setAliasDraft('');
  };

  const handleRemoveAlias = (alias: string) => {
    setAliases((prev) => prev.filter((a) => a !== alias));
  };

  const handleConflictRefresh = async (err: unknown) => {
    const normalized = normalizeIpcError(err);
    if (
      normalized.status === 409 ||
      normalized.code === 'REVISION_CONFLICT' ||
      normalized.code === 'ARTIST_ALREADY_LINKED'
    ) {
      await loadGroups(true);
      setErrorMsg({ key: "数据版本已更新，已自动刷新最新状态，请重试操作。" });
    } else {
      setErrorMsg(errorNotice(err, "操作失败"));
    }
  };

  const handleCreateGroup = async () => {
    if (draftMembers.length < 2) {
      setErrorMsg({ key: "新建总歌手至少需要 2 位成员" });
      return;
    }
    setBusyAction('create');
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const res = await apiCreateArtistGroup({
        expectedRevision: revision,
        memberIds: draftMembers.map((m) => m.id),
        name: nameInput.trim() || undefined,
        aliases: aliases.length > 0 ? aliases : undefined,
      });
      setRevision(res.revision);
      if (res.group) {
        setGroups((prev) => [...prev, res.group!]);
        setActiveGroupId(res.group.id);
        syncFormFromGroup(res.group);
        setDraftMembers([]);
        setNoticeMsg({ key: "总歌手已创建" });
        await loadPhotoWorkspace(res.group.id);
        onSaved?.(res.group.id);
      }
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const handleUpdateGroupProfile = async () => {
    if (!activeGroup) return;
    const trimmedName = nameInput.trim();
    if (!trimmedName) {
      setErrorMsg({ key: "总歌手名称不能为空" });
      return;
    }
    setBusyAction('update');
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const res = await apiUpdateArtistGroup({
        id: activeGroup.id,
        expectedRevision: revision,
        name: trimmedName,
        aliases,
      });
      setRevision(res.revision);
      if (res.group) {
        setGroups((prev) => prev.map((g) => (g.id === res.group!.id ? res.group! : g)));
        syncFormFromGroup(res.group);
        setNoticeMsg({ key: "资料已保存" });
        showToast('success', "歌手资料已保存");
        onSaved?.(res.group.id);
      }
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const handleSaveSingleArtistName = async () => {
    if (!catalogArtist || !isAdmin) return;
    const trimmed = singleNameInput.trim();
    if (!trimmed) {
      setErrorMsg({ key: "展示名不能为空" });
      return;
    }
    setBusyAction('rename-single');
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const updated = await apiUpdateCatalogArtistName({
        artistId: catalogArtist.id,
        displayName: trimmed,
        expectedUpdatedAt: catalogArtist.updatedAt,
      });
      setCatalogArtist(updated);
      setSingleNameInput(updated.displayName?.trim() || updated.originalName);
      setNoticeMsg({ key: "歌手展示名已更新" });
      showToast('success', "歌手展示名已更新");
      onSaved?.(null);
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 409) {
        try {
          const fresh = await apiGetCatalogArtist(catalogArtist.id);
          setCatalogArtist(fresh);
          setSingleNameInput(fresh.displayName?.trim() || fresh.originalName);
        } catch {
          // ignore
        }
        setErrorMsg({ key: "歌手信息已被其他操作更新，已刷新，请重试保存。" });
      } else {
        setErrorMsg(errorNotice(err, "更新展示名失败"));
      }
    } finally {
      setBusyAction(null);
    }
  };

  const handleAddMember = async (cand: ArtistGroupCandidate) => {
    if (!activeGroup) {
      if (draftMembers.some((m) => m.id === cand.id)) return;
      setDraftMembers((prev) => [
        ...prev,
        {
          id: cand.id,
          name: cand.name,
          source: cand.source,
          coverUrl: cand.coverUrl ?? null,
        },
      ]);
      setErrorMsg(null);
      return;
    }

    setBusyAction(`add:${cand.id}`);
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const res = await apiAddArtistGroupMember({
        id: activeGroup.id,
        expectedRevision: revision,
        artistId: cand.id,
      });
      setRevision(res.revision);
      if (res.group) {
        setGroups((prev) => prev.map((g) => (g.id === res.group!.id ? res.group! : g)));
        setNoticeMsg({ key: "已添加成员「{p0}」", params: { p0: cand.name } });
        onSaved?.(res.group.id);
      }
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const handleRemoveMember = async (member: ArtistMemberRef) => {
    if (!activeGroup) {
      setDraftMembers((prev) => prev.filter((m) => m.id !== member.id));
      return;
    }

    setBusyAction(`remove:${member.id}`);
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const res = await apiRemoveArtistGroupMember({
        id: activeGroup.id,
        expectedRevision: revision,
        artistId: member.id,
      });
      setRevision(res.revision);
      if (res.group) {
        setGroups((prev) => prev.map((g) => (g.id === res.group!.id ? res.group! : g)));
        setNoticeMsg({ key: "已移出成员「{p0}」", params: { p0: member.name } });
        onSaved?.(res.group.id);
      } else if (res.dissolved) {
        setGroups((prev) => prev.filter((g) => g.id !== activeGroup.id));
        setActiveGroupId(null);
        syncFormFromGroup(null);
        setNoticeMsg({ key: "总歌手已解散" });
        onSaved?.(null);
      }
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const handleDissolve = async () => {
    if (!activeGroup) return;
    setBusyAction('dissolve');
    setErrorMsg(null);
    try {
      const res = await apiDissolveArtistGroup({
        id: activeGroup.id,
        expectedRevision: revision,
      });
      setRevision(res.revision);
      setGroups((prev) => prev.filter((g) => g.id !== activeGroup.id));
      setActiveGroupId(null);
      setDissolveConfirm(false);
      syncFormFromGroup(null);
      showToast('success', "已解散合并总歌手");
      onSaved?.(null);
      onClose();
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const displayedMembers = activeGroup ? activeGroup.members : draftMembers;
  const activePhotoUrl = previewCandidate
    ? previewCandidate.url
    : photoWorkspace?.photo?.url
      ? resolveMediaUrl(photoWorkspace.photo.url)
      : null;
  const attribution = photoWorkspace?.photo?.attribution ?? photoWorkspace?.photo ?? null;
  const isBusy = busyAction !== null || photoBusy;

  return (
    <Modal
      open={open}
      onClose={onClose}
      ariaLabel={translate("歌手管理")}
      maxWidthClassName="max-w-[880px]"
      zIndexClassName="z-[110]"
      hideCloseButton
      busy={isBusy}
      panelClassName="relative w-full max-w-[880px] rounded-[22px] border border-ft-border-strong bg-ft-popover shadow-ft-popover outline-none backdrop-blur-xl overflow-hidden flex flex-col max-h-[88vh]"
    >
      {/* Header */}
      <div className="flex items-center justify-between border-b border-ft-border px-5 py-3.5 shrink-0">
        <div className="flex items-center gap-2 min-w-0">
          <Users className="w-4 h-4 text-ft-secondary shrink-0" />
          <h2 className="font-display text-ft-body font-semibold text-ft-primary truncate">
            {activeGroup
              ? translate("歌手管理 · {p0}", { p0: activeGroup.name })
              : translate("歌手管理 · {p0}", {
                  p0: initialMember?.name || translate('新建总歌手'),
                })}
          </h2>
          {loading && <Loader2 className="w-3.5 h-3.5 animate-spin text-ft-muted shrink-0" />}
        </div>
        <button
          type="button"
          onClick={onClose}
          disabled={isBusy}
          aria-label={translate("关闭")}
          className="h-7 w-7 rounded-full flex items-center justify-center text-ft-secondary hover:text-ft-primary hover:bg-ft-hover transition-colors disabled:opacity-40"
        >
          <X className="w-4 h-4" />
        </button>
      </div>

      {/* Feedback Banner */}
      {(errorMsg || noticeMsg) && (
        <div className="px-5 pt-3 shrink-0 space-y-1.5">
          {errorMsg && (
            <div className="flex items-center gap-2 rounded-xl bg-rose-500/10 px-3 py-2 text-ft-meta text-rose-500">
              <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
              <span className="flex-1">{translate(errorMsg.key, errorMsg.params)}</span>
            </div>
          )}
          {noticeMsg && !errorMsg && (
            <div className="flex items-center gap-2 rounded-xl bg-ft-elevated px-3 py-2 text-ft-meta text-ft-primary">
              <Check className="h-3.5 w-3.5 shrink-0 text-emerald-500" />
              <span className="flex-1">{translate(noticeMsg.key, noticeMsg.params)}</span>
            </div>
          )}
        </div>
      )}

      {/* Main 2-Column Content */}
      <div className="flex-1 overflow-y-auto px-5 py-4">
        <div className="grid gap-5 md:grid-cols-[minmax(0,1.08fr)_minmax(0,0.92fr)]">
          {/* LEFT COLUMN: 16:9 Photo Workspace + Name / Aliases */}
          <div className="space-y-4">
            {/* Fixed 16:9 Photo Panel */}
            {photoTargetId && photoWorkspace?.managed ? (
              <div className="space-y-2.5">
                <div className="flex items-center justify-between">
                  <span className="text-ft-meta font-medium text-ft-secondary">{translate("歌手写真（16:9）")}</span>
                  {previewCandidate && (
                    <span className="rounded-full bg-amber-500/15 px-2 py-0.5 text-[11px] font-medium text-amber-500">
                      
                      {translate("预览中 · 未保存")}
                    </span>
                  )}
                </div>

                <div className="relative aspect-video w-full overflow-hidden rounded-2xl border border-ft-border bg-ft-elevated">
                  {activePhotoUrl ? (
                    <img
                      src={activePhotoUrl}
                      alt={activeGroup?.name || initialMember?.name || translate("歌手写真")}
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <div className="flex h-full w-full flex-col items-center justify-center gap-1 text-ft-muted">
                      <ImagePlus className="h-6 w-6" />
                      <span className="text-ft-meta">{translate("暂无固定写真")}</span>
                    </div>
                  )}

                  {photoBusy && (
                    <div className="absolute inset-0 flex items-center justify-center bg-black/45 backdrop-blur-[2px]">
                      <Loader2 className="h-5 w-5 animate-spin text-white" />
                    </div>
                  )}
                </div>

                {/* Photo Actions */}
                <div className="flex flex-wrap items-center gap-1.5">
                  <input
                    ref={photoFileInputRef}
                    type="file"
                    accept="image/jpeg,image/png,image/webp"
                    onChange={(e) => void handleUploadPhotoFile(e)}
                    className="hidden"
                  />
                  <button
                    type="button"
                    disabled={photoBusy}
                    onClick={() => void handleAutoPhoto()}
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-ft-meta font-medium text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-45"
                  >
                    <Sparkles className="h-3.5 w-3.5 text-ft-secondary" />
                    <span>{translate("自动匹配")}</span>
                  </button>
                  <button
                    type="button"
                    disabled={photoBusy}
                    onClick={() => setPhotoPickerOpen((v) => !v)}
                    className={`inline-flex h-8 items-center gap-1.5 rounded-lg border px-2.5 text-ft-meta font-medium transition-colors disabled:opacity-45 ${
                      photoPickerOpen
                        ? 'border-ft-primary/40 bg-ft-active text-ft-primary'
                        : 'border-ft-border-strong bg-ft-input text-ft-primary hover:bg-ft-hover'
                    }`}
                  >
                    <Search className="h-3.5 w-3.5 text-ft-secondary" />
                    <span>{photoPickerOpen ? translate("收起候选") : translate("刮削挑选")}</span>
                  </button>
                  <button
                    type="button"
                    disabled={photoBusy}
                    onClick={() => photoFileInputRef.current?.click()}
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-ft-meta font-medium text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-45"
                  >
                    <ImagePlus className="h-3.5 w-3.5 text-ft-secondary" />
                    <span>{translate("上传图片")}</span>
                  </button>
                  {previewCandidate && (
                    <button
                      type="button"
                      disabled={photoBusy}
                      onClick={() => void handleConfirmPhotoCandidate()}
                      className="ml-auto inline-flex h-8 items-center gap-1 rounded-lg bg-ft-accent px-3 text-ft-meta font-medium text-ft-accent-fg hover:bg-ft-accent-hover disabled:opacity-45"
                    >
                      <Check className="h-3.5 w-3.5" />
                      <span>{translate("使用此照片")}</span>
                    </button>
                  )}
                </div>

                {/* Attribution */}
                {!previewCandidate && (attribution?.credit || attribution?.license || attribution?.pageUrl) && (
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[11px] text-ft-muted">
                    {attribution.credit && <span>{translate("摄影：")}{attribution.credit}</span>}
                    {attribution.license && <span>{translate("许可：")}{attribution.license}</span>}
                    {attribution.pageUrl && (
                      <button
                        type="button"
                        onClick={() => void openExternalUrl(attribution.pageUrl!)}
                        className="inline-flex items-center gap-0.5 text-ft-secondary hover:text-ft-primary hover:underline"
                      >
                        <span>{translate("来源页")}</span>
                        <ExternalLink className="h-2.5 w-2.5" />
                      </button>
                    )}
                  </div>
                )}

                {/* Scrape Candidate Picker */}
                {photoPickerOpen && (
                  <div className="rounded-xl border border-ft-border-strong bg-ft-surface p-2.5 space-y-2.5">
                    <form onSubmit={(e) => void handleSearchPhotoCandidates(e)} className="flex gap-1.5">
                      <input
                        type="text"
                        value={photoQuery}
                        onChange={(e) => setPhotoQuery(e.target.value)}
                        placeholder={translate("搜索歌手写真关键词…")}
                        className="h-8 flex-1 rounded-lg border border-ft-border bg-ft-input px-2.5 text-ft-meta text-ft-primary outline-none focus:border-ft-primary/40"
                      />
                      <button
                        type="submit"
                        disabled={photoBusy}
                        className="h-8 rounded-lg bg-ft-accent px-3 text-ft-meta font-medium text-ft-accent-fg disabled:opacity-45"
                      >
                        
                        {translate("搜索")}
                      </button>
                    </form>

                    {photoCandidates.length === 0 ? (
                      <div className="py-4 text-center text-ft-meta text-ft-muted">
                        {photoSearched ? translate("未找到候选写真，可调整关键词重试") : translate("点击搜索查找可选写真")}
                      </div>
                    ) : (
                      <div className="grid grid-cols-3 gap-2 max-h-48 overflow-y-auto pr-0.5">
                        {photoCandidates.map((cand, idx) => {
                          const selected =
                            previewCandidate?.url === cand.url ||
                            (previewCandidate?.id && previewCandidate.id === cand.id);
                          return (
                            <button
                              key={cand.id || `${cand.url}_${idx}`}
                              type="button"
                              onClick={() => setPreviewCandidate(cand)}
                              className={`group relative aspect-video overflow-hidden rounded-lg border transition-all ${
                                selected
                                  ? 'border-ft-accent ring-2 ring-ft-accent/50'
                                  : 'border-ft-border hover:border-ft-primary/40'
                              }`}
                            >
                              <img
                                src={cand.url}
                                alt={cand.credit || translate("候选写真")}
                                loading="lazy"
                                className="h-full w-full object-cover"
                              />
                              {selected && (
                                <span className="absolute right-1 top-1 flex h-4 w-4 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg">
                                  <Check className="h-2.5 w-2.5 stroke-[3]" />
                                </span>
                              )}
                            </button>
                          );
                        })}
                      </div>
                    )}
                  </div>
                )}
              </div>
            ) : null}

            {/* Name & Aliases (Group or Single-source Admin Rename) */}
            {activeGroup ? (
              <div className="space-y-3 border-t border-ft-border pt-3.5">
                <div>
                  <label className="block text-ft-meta text-ft-secondary mb-1">{translate("总歌手名称")}</label>
                  <input
                    type="text"
                    maxLength={256}
                    value={nameInput}
                    onChange={(e) => setNameInput(e.target.value)}
                    className="h-9 w-full rounded-xl border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary outline-none focus:border-ft-primary/40"
                  />
                </div>

                <div>
                  <label className="block text-ft-meta text-ft-secondary mb-1">{translate("别名")}</label>
                  <div className="flex flex-wrap gap-1.5 mb-2">
                    {aliases.length === 0 ? (
                      <span className="text-ft-meta text-ft-muted">{translate("暂无别名")}</span>
                    ) : (
                      aliases.map((alias) => (
                        <span
                          key={alias}
                          className="inline-flex items-center gap-1 rounded-full border border-ft-border-strong bg-ft-surface px-2.5 py-0.5 text-ft-meta text-ft-primary"
                        >
                          <span>{alias}</span>
                          <button
                            type="button"
                            onClick={() => handleRemoveAlias(alias)}
                            aria-label={translate("移除别名 {p0}", { p0: (alias) })}
                            className="text-ft-muted hover:text-ft-primary"
                          >
                            <X className="h-3 w-3" />
                          </button>
                        </span>
                      ))
                    )}
                  </div>
                  <div className="flex gap-1.5">
                    <input
                      type="text"
                      value={aliasDraft}
                      onChange={(e) => setAliasDraft(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter') {
                          e.preventDefault();
                          handleAddAlias();
                        }
                      }}
                      placeholder={translate("输入别名并回车添加")}
                      className="h-8 flex-1 rounded-lg border border-ft-border bg-ft-input px-2.5 text-ft-meta text-ft-primary outline-none"
                    />
                    <button
                      type="button"
                      onClick={handleAddAlias}
                      className="inline-flex h-8 items-center gap-1 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-ft-meta text-ft-primary hover:bg-ft-hover"
                    >
                      <Plus className="h-3.5 w-3.5" />
                      <span>{translate("添加")}</span>
                    </button>
                  </div>
                </div>
              </div>
            ) : (
              <div className="space-y-3 border-t border-ft-border pt-3.5">
                {isAdmin && catalogArtist ? (
                  <div>
                    <label className="block text-ft-meta text-ft-secondary mb-1">
                      
                      {translate("展示名")}
                    </label>
                    <div className="flex gap-1.5">
                      <input
                        type="text"
                        maxLength={256}
                        value={singleNameInput}
                        onChange={(e) => setSingleNameInput(e.target.value)}
                        className="h-9 flex-1 rounded-xl border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary outline-none focus:border-ft-primary/40"
                      />
                      <button
                        type="button"
                        disabled={isBusy || !singleNameInput.trim()}
                        onClick={() => void handleSaveSingleArtistName()}
                        className="h-9 shrink-0 rounded-xl bg-ft-accent px-3.5 text-ft-meta font-medium text-ft-accent-fg hover:bg-ft-accent-hover disabled:opacity-45"
                      >
                        {busyAction === 'rename-single' ? translate("保存中…") : translate("保存名称")}
                      </button>
                    </div>
                  </div>
                ) : null}

                <div>
                  <label className="block text-ft-meta text-ft-secondary mb-1">
                    
                    {translate("总歌手名称")}
                  </label>
                  <input
                    type="text"
                    maxLength={256}
                    value={nameInput}
                    onChange={(e) => setNameInput(e.target.value)}
                    placeholder={translate("合并后的总歌手名称")}
                    className="h-9 w-full rounded-xl border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary outline-none focus:border-ft-primary/40"
                  />
                </div>
              </div>
            )}
          </div>

          {/* RIGHT COLUMN: Members & Manual Candidate Search */}
          <div className="space-y-4 md:border-l md:border-ft-border md:pl-5">
            <div className="space-y-2">
              <div className="flex items-center justify-between">
                <span className="text-ft-meta font-medium text-ft-secondary">
                  {activeGroup ? translate("已合并来源成员 ({p0})", { p0: (displayedMembers.length) }) : translate("待合并成员 ({p0})", { p0: (displayedMembers.length) })}
                </span>
              </div>
              <div className="space-y-1.5 max-h-48 overflow-y-auto pr-0.5">
                {displayedMembers.length === 0 ? (
                  <div className="rounded-xl border border-ft-border bg-ft-input/40 py-4 text-center text-ft-meta text-ft-muted">
                    
                    {translate("暂无成员，请在下方搜索并添加")}
                  </div>
                ) : (
                  displayedMembers.map((member) => {
                    const cover = resolveMediaUrl(member.coverUrl);
                    return (
                      <div
                        key={member.id}
                        className="flex items-center gap-2.5 rounded-xl border border-ft-border bg-ft-input/50 px-2.5 py-2"
                      >
                        {cover ? (
                          <img
                            src={cover}
                            alt={member.name}
                            className="h-8 w-8 shrink-0 rounded-full object-cover"
                          />
                        ) : (
                          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-ft-elevated text-ft-muted">
                            <Users className="h-3.5 w-3.5" />
                          </div>
                        )}
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-ft-meta font-medium text-ft-primary">
                            {member.name}
                          </div>
                          <div className="truncate text-[11px] text-ft-muted">
                            {getSourceFullName(member.source || 'local')}
                          </div>
                        </div>
                        <button
                          type="button"
                          disabled={isBusy}
                          onClick={() => void handleRemoveMember(member)}
                          title={translate("移出成员")}
                          aria-label={translate("移出成员 {p0}", { p0: (member.name) })}
                          className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-ft-muted transition-colors hover:bg-rose-500/10 hover:text-rose-500 disabled:opacity-40"
                        >
                          <UserMinus className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    );
                  })
                )}
              </div>
            </div>

            {/* Manual Candidate Search */}
            <div className="space-y-2 border-t border-ft-border pt-3.5">
              <div className="text-ft-meta font-medium text-ft-secondary">{translate("搜索合并来源成员")}</div>
              <form onSubmit={(e) => void handleManualSearch(e)} className="flex gap-1.5">
                <input
                  type="text"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder={translate("输入歌手名搜索…")}
                  className="h-8 flex-1 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-ft-meta text-ft-primary outline-none focus:border-ft-primary/40"
                />
                <button
                  type="submit"
                  disabled={searching || !searchQuery.trim()}
                  className="inline-flex h-8 shrink-0 items-center gap-1 rounded-lg bg-ft-accent px-3 text-ft-meta font-medium text-ft-accent-fg disabled:opacity-45"
                >
                  {searching ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <Search className="h-3.5 w-3.5" />
                  )}
                  <span>{translate("搜索")}</span>
                </button>
              </form>

              <div className="max-h-56 overflow-y-auto space-y-1.5 pr-0.5">
                {!hasSearched ? (
                  <div className="py-4 text-center text-ft-meta text-ft-muted">
                    
                    {translate("输入关键词搜索")}
                  </div>
                ) : candidates.length === 0 ? (
                  <div className="py-4 text-center text-ft-meta text-ft-muted">{translate("未找到匹配的候选歌手")}</div>
                ) : (
                  candidates.map((cand) => {
                    const already = displayedMembers.some((m) => m.id === cand.id);
                    const cover = resolveMediaUrl(cand.coverUrl);
                    return (
                      <div
                        key={cand.id}
                        className="flex items-center gap-2.5 rounded-xl border border-ft-border bg-ft-surface px-2.5 py-2"
                      >
                        {cover ? (
                          <img
                            src={cover}
                            alt={cand.name}
                            className="h-8 w-8 shrink-0 rounded-full object-cover"
                          />
                        ) : (
                          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-ft-elevated text-ft-muted">
                            <Users className="h-3.5 w-3.5" />
                          </div>
                        )}
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-ft-meta font-medium text-ft-primary">
                            {cand.name}
                          </div>
                          <div className="truncate text-[11px] text-ft-muted">
                            {getSourceFullName(cand.source)}
                          </div>
                        </div>
                        <button
                          type="button"
                          disabled={already || isBusy}
                          onClick={() => void handleAddMember(cand)}
                          className="inline-flex h-7 shrink-0 items-center gap-1 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-[11px] font-medium text-ft-primary hover:bg-ft-hover disabled:opacity-40"
                        >
                          {already ? (
                            <span>{translate("已添加")}</span>
                          ) : (
                            <>
                              <UserPlus className="h-3 w-3" />
                              <span>{translate("添加")}</span>
                            </>
                          )}
                        </button>
                      </div>
                    );
                  })
                )}
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* Footer */}
      <div className="flex items-center justify-between border-t border-ft-border px-5 py-3 shrink-0">
        <div>
          {activeGroup ? (
            dissolveConfirm ? (
              <div className="flex items-center gap-2">
                <span className="text-ft-meta text-rose-500">{translate("确定解散该合并总歌手？")}</span>
                <button
                  type="button"
                  disabled={isBusy}
                  onClick={() => void handleDissolve()}
                  className="rounded-lg bg-ft-danger px-2.5 py-1 text-ft-meta font-medium text-ft-danger-fg hover:bg-ft-danger-hover disabled:opacity-50"
                >
                  
                  {translate("确认解散")}
                </button>
                <button
                  type="button"
                  disabled={isBusy}
                  onClick={() => setDissolveConfirm(false)}
                  className="rounded-lg px-2 py-1 text-ft-meta text-ft-secondary hover:bg-ft-hover"
                >
                  
                  {translate("取消")}
                </button>
              </div>
            ) : (
              <button
                type="button"
                disabled={isBusy}
                onClick={() => setDissolveConfirm(true)}
                className="inline-flex items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-ft-meta font-medium text-rose-500 hover:bg-rose-500/10 disabled:opacity-40"
              >
                <Trash2 className="h-3.5 w-3.5" />
                <span>{translate("解散合并")}</span>
              </button>
            )
          ) : null}
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={isBusy}
            onClick={onClose}
            className="h-9 rounded-full bg-ft-elevated px-4 text-ft-nav text-ft-primary hover:bg-ft-active disabled:opacity-45"
          >
            
            {translate("取消")}
          </button>
          {activeGroup ? (
            <button
              type="button"
              disabled={isBusy || !nameInput.trim()}
              onClick={() => void handleUpdateGroupProfile()}
              className="inline-flex h-9 items-center gap-1.5 rounded-full bg-ft-accent px-5 text-ft-nav font-medium text-ft-accent-fg hover:bg-ft-accent-hover disabled:opacity-45"
            >
              {busyAction === 'update' && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              <span>{translate("完成")}</span>
            </button>
          ) : (
            <button
              type="button"
              disabled={isBusy || draftMembers.length < 2}
              onClick={() => void handleCreateGroup()}
              className="inline-flex h-9 items-center gap-1.5 rounded-full bg-ft-accent px-5 text-ft-nav font-medium text-ft-accent-fg hover:bg-ft-accent-hover disabled:opacity-45"
            >
              {busyAction === 'create' && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              <span>{translate("创建总歌手")}</span>
            </button>
          )}
        </div>
      </div>
    </Modal>
  );
};

export default ArtistManageDialog;
