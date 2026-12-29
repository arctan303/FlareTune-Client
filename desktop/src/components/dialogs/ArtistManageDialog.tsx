import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  Check,
  Loader2,
  Plus,
  Search,
  Trash2,
  UserMinus,
  UserPlus,
  Users,
  X,
} from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import {
  apiAddArtistGroupMember,
  apiCreateArtistGroup,
  apiDissolveArtistGroup,
  apiListArtistGroups,
  apiRemoveArtistGroupMember,
  apiSearchArtistGroupCandidates,
  apiUpdateArtistGroup,
  normalizeIpcError,
} from '../../lib/ipc';
import { getSourceFullName, resolveMediaUrl } from '../../lib/media';
import type {
  ArtistGroup,
  ArtistGroupCandidate,
  ArtistMemberRef,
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

export const ArtistManageDialog: React.FC<ArtistManageDialogProps> = ({
  open,
  initialGroupId = null,
  initialMember = null,
  onClose,
  onSaved,
}) => {
  const [loading, setLoading] = useState(false);
  const [revision, setRevision] = useState(0);
  const [groups, setGroups] = useState<ArtistGroup[]>([]);
  const [activeGroupId, setActiveGroupId] = useState<string | null>(null);

  // Editable group profile fields
  const [nameInput, setNameInput] = useState('');
  const [aliases, setAliases] = useState<string[]>([]);
  const [aliasDraft, setAliasDraft] = useState('');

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
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [noticeMsg, setNoticeMsg] = useState<string | null>(null);

  const activeGroup = useMemo(
    () => (activeGroupId ? groups.find((g) => g.id === activeGroupId) ?? null : null),
    [groups, activeGroupId]
  );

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

  const loadGroups = useCallback(
    async (preserveForm = false) => {
      setLoading(true);
      setErrorMsg(null);
      try {
        const res = await apiListArtistGroups();
        const nextGroups = res.groups ?? [];
        setRevision(res.revision ?? 0);
        setGroups(nextGroups);

        if (!preserveForm) {
          let matched: ArtistGroup | null = null;
          if (initialGroupId) {
            matched = nextGroups.find((g) => g.id === initialGroupId) ?? null;
          }
          if (!matched && initialMember) {
            matched =
              nextGroups.find((g) => g.members.some((m) => m.id === initialMember.id)) ?? null;
          }

          if (matched) {
            setActiveGroupId(matched.id);
            syncFormFromGroup(matched);
            setDraftMembers([]);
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
          }
        }
      } catch (err) {
        setErrorMsg(normalizeIpcError(err).message || '加载总歌手列表失败');
      } finally {
        setLoading(false);
      }
    },
    [initialGroupId, initialMember, syncFormFromGroup]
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

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !busyAction) {
        onClose();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open, busyAction, onClose]);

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
      setErrorMsg(normalizeIpcError(err).message || '搜索候选歌手失败');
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
    if (normalized.status === 409) {
      await loadGroups(true);
      setErrorMsg('数据版本已更新，已刷新最新状态，请重试操作。');
    } else {
      setErrorMsg(normalized.message || '操作失败');
    }
  };

  const handleCreateGroup = async () => {
    if (draftMembers.length < 2) {
      setErrorMsg('新建总歌手至少需要 2 位成员');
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
        setNoticeMsg('总歌手已创建');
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
      setErrorMsg('总歌手名称不能为空');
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
        setNoticeMsg('资料已保存');
        onSaved?.(res.group.id);
      }
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const handleAddMember = async (cand: ArtistGroupCandidate) => {
    if (!activeGroup) {
      // Draft mode: add to local list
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
        setNoticeMsg(`已添加成员「${cand.name}」`);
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
        // Single remaining member is preserved without auto-dissolving
        setGroups((prev) => prev.map((g) => (g.id === res.group!.id ? res.group! : g)));
        setNoticeMsg(`已移出成员「${member.name}」`);
        onSaved?.(res.group.id);
      }
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const handleDissolveGroup = async () => {
    if (!activeGroup) return;
    setBusyAction('dissolve');
    setErrorMsg(null);
    setNoticeMsg(null);
    try {
      const res = await apiDissolveArtistGroup({
        id: activeGroup.id,
        expectedRevision: revision,
      });
      setRevision(res.revision);
      setGroups((prev) => prev.filter((g) => g.id !== activeGroup.id));
      setActiveGroupId(null);
      setDissolveConfirm(false);
      onSaved?.(null);
      onClose();
    } catch (err) {
      await handleConflictRefresh(err);
    } finally {
      setBusyAction(null);
    }
  };

  const { mounted, exiting } = usePresence(open, 145);

  if (!mounted) return null;

  const currentMembers = activeGroup ? activeGroup.members : draftMembers;
  const memberIdSet = new Set(currentMembers.map((m) => m.id));

  return (
    <div
      className={`fixed inset-0 z-[110] bg-black/70 backdrop-blur-sm flex items-center justify-center p-4 ${
        exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
      }`}
      onClick={() => !busyAction && onClose()}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="总歌手管理"
        onClick={(e) => e.stopPropagation()}
        className={`w-full max-w-3xl max-h-[85vh] flex flex-col rounded-2xl bg-ft-popover border border-ft-border-strong shadow-ft-popover backdrop-blur-xl overflow-hidden text-ft-primary ${
          exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
        }`}
      >
        {/* Header */}
        <header className="shrink-0 px-5 py-4 border-b border-ft-border flex items-center justify-between gap-3">
          <div>
            <h2 className="text-ft-section font-semibold text-ft-primary">
              {activeGroup ? '管理总歌手' : '新建总歌手'}
            </h2>
            <p className="text-ft-meta text-ft-secondary mt-0.5">
              {activeGroup
                ? '编辑聚合名称、别名及各音源成员'
                : '将不同音源的同一位歌手合并为总歌手（至少选择 2 位成员）'}
            </p>
          </div>
          <button
            type="button"
            disabled={Boolean(busyAction)}
            onClick={onClose}
            aria-label="关闭"
            className="h-8 w-8 rounded-full flex items-center justify-center text-ft-secondary hover:text-ft-primary hover:bg-ft-hover transition-colors"
          >
            <X className="w-4 h-4" />
          </button>
        </header>

        {(errorMsg || noticeMsg) && (
          <div
            className={`shrink-0 px-5 py-2 text-ft-meta border-b border-ft-border ${
              errorMsg ? 'bg-rose-500/15 text-rose-500 dark:text-rose-300' : 'bg-ft-hover text-ft-primary'
            }`}
          >
            {errorMsg || noticeMsg}
          </div>
        )}

        {/* Two-column desktop workbench */}
        {loading ? (
          <div className="flex-1 py-16 flex items-center justify-center gap-2 text-ft-body text-ft-secondary">
            <Loader2 className="w-4 h-4 animate-spin" />
            <span>正在加载歌手分组信息…</span>
          </div>
        ) : (
          <div className="flex-1 min-h-0 overflow-y-auto grid grid-cols-1 md:grid-cols-2 divide-y md:divide-y-0 md:divide-x divide-ft-border">
            {/* Left Column: Name & Aliases */}
            <div className="p-5 space-y-4">
              <div>
                <label className="block text-ft-meta text-ft-secondary mb-1.5">总歌手名称</label>
                <input
                  type="text"
                  value={nameInput}
                  onChange={(e) => setNameInput(e.target.value)}
                  placeholder="输入显示名称"
                  className="w-full h-10 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none focus:border-ft-primary/40"
                />
              </div>

              <div>
                <label className="block text-ft-meta text-ft-secondary mb-1.5">别名</label>
                <div className="flex items-center gap-2">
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
                    placeholder="添加别名后按回车"
                    className="flex-1 h-9 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none focus:border-ft-primary/40"
                  />
                  <button
                    type="button"
                    onClick={handleAddAlias}
                    className="h-9 px-3 rounded-xl bg-ft-elevated hover:bg-ft-active text-ft-nav text-ft-primary flex items-center gap-1 transition-colors"
                  >
                    <Plus className="w-3.5 h-3.5" />
                    <span>添加</span>
                  </button>
                </div>

                {aliases.length > 0 && (
                  <div className="mt-2.5 flex flex-wrap gap-1.5">
                    {aliases.map((alias) => (
                      <span
                        key={alias}
                        className="inline-flex items-center gap-1 pl-2.5 pr-1.5 py-1 rounded-full bg-ft-elevated border border-ft-border text-ft-meta text-ft-primary"
                      >
                        <span>{alias}</span>
                        <button
                          type="button"
                          onClick={() => handleRemoveAlias(alias)}
                          aria-label={`移除别名 ${alias}`}
                          className="p-0.5 rounded-full text-ft-secondary hover:text-ft-primary hover:bg-ft-hover"
                        >
                          <X className="w-3 h-3" />
                        </button>
                      </span>
                    ))}
                  </div>
                )}
              </div>

              {/* Current Members */}
              <div className="pt-2">
                <div className="flex items-center justify-between mb-2">
                  <span className="text-ft-meta font-medium text-ft-secondary">
                    已包含成员（{currentMembers.length}）
                  </span>
                  {!activeGroup && currentMembers.length < 2 && (
                    <span className="text-ft-meta text-amber-500">还需至少 {2 - currentMembers.length} 位</span>
                  )}
                </div>

                {currentMembers.length === 0 ? (
                  <p className="text-ft-meta text-ft-muted py-4 text-center rounded-xl bg-ft-input">
                    请从右侧搜索并添加成员歌手
                  </p>
                ) : (
                  <div className="space-y-1.5 max-h-52 overflow-y-auto pr-0.5">
                    {currentMembers.map((member) => {
                      const avatar = resolveMediaUrl(member.coverUrl);
                      const removing = busyAction === `remove:${member.id}`;
                      return (
                        <div
                          key={member.id}
                          className="flex items-center gap-2.5 p-2 rounded-xl bg-ft-input border border-ft-border"
                        >
                          <div className="w-9 h-9 rounded-full overflow-hidden bg-ft-elevated shrink-0">
                            {avatar ? (
                              <img src={avatar} alt="" className="w-full h-full object-cover" />
                            ) : (
                              <div className="w-full h-full flex items-center justify-center text-ft-muted">
                                <Users className="w-4 h-4" />
                              </div>
                            )}
                          </div>
                          <div className="min-w-0 flex-1">
                            <p className="text-ft-nav font-medium text-ft-primary truncate">{member.name}</p>
                            <p className="text-ft-meta text-ft-secondary truncate">
                              {getSourceFullName(member.source)}
                            </p>
                          </div>
                          <button
                            type="button"
                            disabled={Boolean(busyAction)}
                            onClick={() => void handleRemoveMember(member)}
                            title="移出成员"
                            aria-label={`移出成员 ${member.name}`}
                            className="h-7 w-7 rounded-full flex items-center justify-center text-ft-secondary hover:text-rose-500 hover:bg-rose-500/12 transition-colors disabled:opacity-40"
                          >
                            {removing ? (
                              <Loader2 className="w-3.5 h-3.5 animate-spin" />
                            ) : (
                              <UserMinus className="w-3.5 h-3.5" />
                            )}
                          </button>
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>
            </div>

            {/* Right Column: Manual Candidate Search */}
            <div className="p-5 flex flex-col min-h-0">
              <label className="block text-ft-meta text-ft-secondary mb-1.5">搜索并添加成员歌手</label>
              <form onSubmit={handleManualSearch} className="flex items-center gap-2">
                <input
                  type="text"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder="输入歌手名称手动搜索…"
                  className="flex-1 h-9 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none focus:border-ft-primary/40"
                />
                <button
                  type="submit"
                  disabled={searching || !searchQuery.trim()}
                  className="h-9 px-3.5 rounded-xl bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-nav font-medium flex items-center gap-1.5 shrink-0 disabled:opacity-40 transition-colors"
                >
                  {searching ? (
                    <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  ) : (
                    <Search className="w-3.5 h-3.5" />
                  )}
                  <span>搜索</span>
                </button>
              </form>

              <div className="mt-3 flex-1 overflow-y-auto space-y-1.5 max-h-80 pr-0.5">
                {!hasSearched ? (
                  <div className="py-12 text-center text-ft-meta text-ft-muted">
                    输入关键词并点击「搜索」查找跨源候选歌手。
                  </div>
                ) : candidates.length === 0 ? (
                  <div className="py-12 text-center text-ft-meta text-ft-muted">未找到匹配的候选歌手</div>
                ) : (
                  candidates.map((cand) => {
                    const alreadyAdded = memberIdSet.has(cand.id);
                    const inOtherGroup = Boolean(cand.groupId && cand.groupId !== activeGroup?.id);
                    const adding = busyAction === `add:${cand.id}`;
                    const avatar = resolveMediaUrl(cand.coverUrl);
                    return (
                      <div
                        key={cand.id}
                        className="flex items-center gap-2.5 p-2 rounded-xl bg-ft-input hover:bg-ft-hover border border-ft-border transition-colors"
                      >
                        <div className="w-9 h-9 rounded-full overflow-hidden bg-ft-elevated shrink-0">
                          {avatar ? (
                            <img src={avatar} alt="" className="w-full h-full object-cover" />
                          ) : (
                            <div className="w-full h-full flex items-center justify-center text-ft-muted">
                              <Users className="w-4 h-4" />
                            </div>
                          )}
                        </div>
                        <div className="min-w-0 flex-1">
                          <p className="text-ft-nav font-medium text-ft-primary truncate">{cand.name}</p>
                          <p className="text-ft-meta text-ft-secondary truncate">
                            {getSourceFullName(cand.source)}
                            {inOtherGroup && cand.groupName ? ` · 已归属「${cand.groupName}」` : ''}
                          </p>
                        </div>
                        <button
                          type="button"
                          disabled={alreadyAdded || inOtherGroup || Boolean(busyAction)}
                          onClick={() => void handleAddMember(cand)}
                          className={`h-7 px-2.5 rounded-full text-ft-meta flex items-center gap-1 shrink-0 transition-colors ${
                            alreadyAdded
                              ? 'bg-ft-elevated text-ft-secondary cursor-default'
                              : inOtherGroup
                              ? 'bg-ft-input text-ft-muted cursor-not-allowed'
                              : 'bg-ft-active hover:bg-ft-accent hover:text-ft-accent-fg text-ft-primary'
                          }`}
                        >
                          {adding ? (
                            <Loader2 className="w-3 h-3 animate-spin" />
                          ) : alreadyAdded ? (
                            <>
                              <Check className="w-3 h-3" />
                              <span>已选</span>
                            </>
                          ) : (
                            <>
                              <UserPlus className="w-3 h-3" />
                              <span>添加</span>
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
        )}

        {/* Footer: Left Dissolve (with inline confirmation) + Right Cancel / Save */}
        <footer className="shrink-0 px-5 py-3.5 border-t border-ft-border bg-ft-sidebar flex items-center justify-between gap-3 flex-wrap">
          <div>
            {activeGroup && (
              dissolveConfirm ? (
                <div className="flex items-center gap-2">
                  <span className="text-ft-meta text-rose-500 flex items-center gap-1">
                    <AlertTriangle className="w-3.5 h-3.5" />
                    确认解散此总歌手？
                  </span>
                  <button
                    type="button"
                    disabled={Boolean(busyAction)}
                    onClick={() => void handleDissolveGroup()}
                    className="h-8 px-3 rounded-full bg-rose-500 hover:bg-rose-400 text-white text-ft-meta font-medium flex items-center gap-1 transition-colors disabled:opacity-50"
                  >
                    {busyAction === 'dissolve' && <Loader2 className="w-3 h-3 animate-spin" />}
                    <span>确认解散</span>
                  </button>
                  <button
                    type="button"
                    disabled={Boolean(busyAction)}
                    onClick={() => setDissolveConfirm(false)}
                    className="h-8 px-2.5 rounded-full bg-ft-elevated text-ft-primary text-ft-meta hover:bg-ft-active"
                  >
                    取消
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  disabled={Boolean(busyAction)}
                  onClick={() => setDissolveConfirm(true)}
                  className="h-8 px-3 rounded-full text-ft-meta text-rose-500 hover:bg-rose-500/12 flex items-center gap-1.5 transition-colors"
                >
                  <Trash2 className="w-3.5 h-3.5" />
                  <span>解散总歌手</span>
                </button>
              )
            )}
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={Boolean(busyAction)}
              onClick={onClose}
              className="h-9 px-4 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-body text-ft-primary transition-colors"
            >
              取消
            </button>
            {activeGroup ? (
              <button
                type="button"
                disabled={Boolean(busyAction) || !nameInput.trim()}
                onClick={() => void handleUpdateGroupProfile()}
                className="h-9 px-5 rounded-full bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-body font-medium flex items-center gap-1.5 disabled:opacity-40 transition-colors"
              >
                {busyAction === 'update' && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                <span>完成</span>
              </button>
            ) : (
              <button
                type="button"
                disabled={Boolean(busyAction) || draftMembers.length < 2}
                onClick={() => void handleCreateGroup()}
                className="h-9 px-5 rounded-full bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-body font-medium flex items-center gap-1.5 disabled:opacity-40 transition-colors"
              >
                {busyAction === 'create' && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                <span>创建总歌手（{draftMembers.length}）</span>
              </button>
            )}
          </div>
        </footer>
      </div>
    </div>
  );
};

export default ArtistManageDialog;
