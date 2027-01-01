import { useLocale, t as translate, type MessageKey } from '../../i18n';
import { FormEvent, KeyboardEvent, useState } from 'react';
import {
  AlertCircle,
  Eye,
  EyeOff,
  Globe,
  Loader2,
  LockKeyhole,
  ShieldCheck,
  UserRound,
} from 'lucide-react';
import { normalizeInstanceOrigin } from '../../core/googleAuth';
type LocalMessage = { messageKey: MessageKey; params?: Record<string, string | number> };

const SHORT_PASSWORD_KEY: MessageKey = '新密码至少需要 8 位';
const MISMATCH_PASSWORD_KEY: MessageKey = '两次输入的新密码不一致';
const SAME_PASSWORD_KEY: MessageKey = '新密码不能与临时密码相同';
import { useAuthStore } from '../../stores/authStore';
import { showToast } from '../../stores/toastStore';
import { BrandMark } from '../common/BrandMark';
import { ServerCompatNotice } from '../common/ServerCompatNotice';
import { ClientUpdateControl } from '../common/ClientUpdateControl';

const inputClass =
  'ft-login-input h-[46px] w-full rounded-xl border bg-ft-input pl-10 pr-3.5 text-ft-body text-ft-primary placeholder:text-ft-muted outline-none transition-all duration-150 disabled:opacity-60';

const primaryButtonClass =
  'flex h-[46px] w-full items-center justify-center gap-2 rounded-xl bg-ft-accent px-4 text-ft-nav font-semibold text-ft-accent-fg shadow-sm transition-all duration-150 hover:-translate-y-[1px] hover:bg-ft-accent-hover hover:shadow-md active:translate-y-0 active:scale-[0.99] disabled:pointer-events-none disabled:opacity-60';

const secondaryButtonClass =
  'flex h-[46px] w-full items-center justify-center gap-2.5 rounded-xl border border-ft-border-strong bg-ft-surface px-4 text-ft-nav font-medium text-ft-primary transition-all duration-150 hover:bg-ft-hover active:scale-[0.99] disabled:pointer-events-none disabled:opacity-60';

function formatInstanceHost(origin: string): string {
  try {
    return new URL(origin).host || origin;
  } catch {
    return origin.replace(/^https?:\/\//, '').replace(/\/+$/, '');
  }
}

function GoogleBrandMark({ className }: { className?: string }) {
  useLocale();
  return (
    <svg viewBox="0 0 48 48" className={className} aria-hidden="true">
      <path
        fill="#EA4335"
        d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"
      />
      <path
        fill="#4285F4"
        d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"
      />
      <path
        fill="#FBBC05"
        d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"
      />
      <path
        fill="#34A853"
        d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"
      />
    </svg>
  );
}

function FormNotice({ children }: { children: React.ReactNode }) {
  useLocale();
  return (
    <div
      role="alert"
      className="ft-login-notice-danger flex items-start gap-2 rounded-xl border bg-ft-danger-bg px-3 py-2.5 text-ft-meta text-ft-danger"
    >
      <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
      <span className="min-w-0 break-words">{children}</span>
    </div>
  );
}

interface PasswordInputProps {
  label: string;
  value: string;
  onChange: (value: string) => void;
  placeholder: string;
  autoComplete: string;
  disabled?: boolean;
  autoFocus?: boolean;
  required?: boolean;
}

function PasswordInput({
  label,
  value,
  onChange,
  placeholder,
  autoComplete,
  disabled,
  autoFocus,
  required,
}: PasswordInputProps) {
  useLocale();
  const [visible, setVisible] = useState(false);
  const [capsLock, setCapsLock] = useState(false);

  const trackCapsLock = (e: KeyboardEvent<HTMLInputElement>) => {
    setCapsLock(e.getModifierState?.('CapsLock') === true);
  };

  return (
    <label className="block space-y-1.5">
      <span className="text-ft-nav font-medium text-ft-primary">{label}</span>
      <div className="relative">
        <LockKeyhole className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-ft-muted" />
        <input
          type={visible ? 'text' : 'password'}
          autoComplete={autoComplete}
          required={required}
          disabled={disabled}
          autoFocus={autoFocus}
          spellCheck={false}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={trackCapsLock}
          onKeyUp={trackCapsLock}
          onBlur={() => setCapsLock(false)}
          placeholder={placeholder}
          className={`${inputClass} pr-11`}
        />
        <button
          type="button"
          aria-label={visible ? translate("隐藏密码") : translate("显示密码")}
          title={visible ? translate("隐藏密码") : translate("显示密码")}
          onClick={() => setVisible((v) => !v)}
          className="absolute right-1.5 top-1/2 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-lg text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-secondary"
        >
          {visible ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
        </button>
      </div>
      {capsLock && (
        <p role="status" className="text-[12px] text-ft-warning">
          
          {translate("大写锁定已开启")}
        </p>
      )}
    </label>
  );
}

export function LoginView() {
  useLocale();
  const baseUrl = useAuthStore((s) => s.baseUrl);
  const loading = useAuthStore((s) => s.loading);
  const error = useAuthStore((s) => s.error);
  const mustChangePassword = useAuthStore((s) => s.mustChangePassword);
  const login = useAuthStore((s) => s.login);
  const checkInstance = useAuthStore((s) => s.checkInstance);
  const changePassword = useAuthStore((s) => s.changePassword);
  const clearError = useAuthStore((s) => s.clearError);
  const googleStatus = useAuthStore((s) => s.googleStatus);
  const googleProbeFailed = useAuthStore((s) => s.googleProbeFailed);
  const googleLoading = useAuthStore((s) => s.googleLoading);
  const googleAwaiting = useAuthStore((s) => s.googleAwaiting);
  const pendingGoogleOrigin = useAuthStore((s) => s.pendingGoogleOrigin);
  const probeGoogleStatus = useAuthStore((s) => s.probeGoogleStatus);
  const startGoogleLogin = useAuthStore((s) => s.startGoogleLogin);
  const reopenGoogleLogin = useAuthStore((s) => s.reopenGoogleLogin);
  const cancelGoogleLogin = useAuthStore((s) => s.cancelGoogleLogin);
  const resetGoogleState = useAuthStore((s) => s.resetGoogleState);

  const [step, setStep] = useState<'instance' | 'credentials'>(
    googleAwaiting && pendingGoogleOrigin ? 'credentials' : 'instance'
  );
  const [instanceUrl, setInstanceUrl] = useState(baseUrl);
  const [confirmedOrigin, setConfirmedOrigin] = useState(
    googleAwaiting && pendingGoogleOrigin ? pendingGoogleOrigin : ''
  );
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [checking, setChecking] = useState(false);
  const [localError, setLocalError] = useState<LocalMessage | null>(null);

  const handleCheckInstance = async (e: FormEvent) => {
    e.preventDefault();
    if (loading || checking) return;
    setLocalError(null);
    clearError();
    resetGoogleState();
    setChecking(true);
    try {
      const issue = await checkInstance(instanceUrl);
      if (issue) {
        setLocalError(issue);
        return;
      }
      const origin = normalizeInstanceOrigin(instanceUrl);
      setInstanceUrl(origin);
      setConfirmedOrigin(origin);
      setPassword('');
      setStep('credentials');
      // Password sign-in is ready immediately; the optional Google probe runs in the background.
      void probeGoogleStatus(origin);
    } finally {
      setChecking(false);
    }
  };

  const handleChangeInstance = () => {
    if (loading || checking) return;
    resetGoogleState();
    clearError();
    setLocalError(null);
    setStep('instance');
    setConfirmedOrigin('');
    setUsername('');
    setPassword('');
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (loading || checking) return;
    setLocalError(null);
    clearError();
    await login(confirmedOrigin || instanceUrl, username, password);
  };

  const handleChangePassword = async (e: FormEvent) => {
    e.preventDefault();
    if (loading) return;
    setLocalError(null);
    clearError();
    if (newPassword.length < 8) {
      setLocalError({ messageKey: SHORT_PASSWORD_KEY });
      return;
    }
    if (newPassword !== confirmPassword) {
      setLocalError({ messageKey: MISMATCH_PASSWORD_KEY });
      return;
    }
    if (newPassword === currentPassword) {
      setLocalError({ messageKey: SAME_PASSWORD_KEY });
      return;
    }
    const ok = await changePassword(currentPassword, newPassword);
    if (ok) {
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      showToast('success', "密码已更新，请使用新密码重新登录");
    }
  };

  const displayError = localError
    ? translate(localError.messageKey, localError.params)
    : error
      ? translate(error.messageKey, error.params)
      : null;
  const showGoogleButton = Boolean(googleStatus?.enabled && googleStatus.desktopLoopback);
  const showGoogleUpgradeHint = Boolean(googleStatus?.enabled && !googleStatus.desktopLoopback);
  const formMode = mustChangePassword ? 'password' : step;

  return (
    <div className="relative flex flex-1 overflow-x-hidden overflow-y-auto">
      {/* Ambient wash + giant hollow outline watermark */}
      <div aria-hidden="true" className="pointer-events-none absolute inset-0 overflow-hidden">
        <div className="ft-login-ambient-top absolute -top-24 left-[18%] h-80 w-[480px] rounded-full blur-3xl" />
        <div className="ft-login-ambient-bottom absolute -right-24 bottom-4 h-80 w-96 rounded-full blur-3xl" />
        <div className="ft-login-backdrop-text absolute bottom-[-6%] left-[-1%] whitespace-nowrap text-[clamp(140px,22vw,280px)]">
          TUNE
        </div>
      </div>

      <div className="relative z-10 mx-auto my-auto grid w-full max-w-[1040px] grid-cols-1 items-center gap-10 px-6 py-8 lg:grid-cols-[minmax(0,1fr)_420px] lg:gap-16 lg:px-12">
        {/* Left editorial hero */}
        <section className="min-w-0">
          <div className="flex items-center gap-3">
            <BrandMark className="h-9 w-9 shrink-0" />
            <span className="text-[22px] font-bold tracking-[-0.04em] text-ft-primary">
              FlareTune
            </span>
          </div>

          <div key={formMode} className="ft-login-step-enter mt-7 lg:mt-10">
            <h1 className="text-[34px] font-bold leading-[1.12] tracking-[-0.045em] text-ft-primary sm:text-[42px] lg:text-[52px]">
              {mustChangePassword ? (
                translate("设置新密码")
              ) : step === 'instance' ? (
                <>
                  
                  {translate("连接你的")}
                  <br className="hidden lg:inline" />  {translate("FlareTune 实例")}
                </>
              ) : (
                translate("欢迎回来")
              )}
            </h1>
          </div>

          {/* Minimal editorial step rail */}
          {mustChangePassword ? (
            <div aria-hidden="true" className="mt-8 hidden max-w-[340px] lg:block">
              <div className="font-mono text-[11px] font-semibold uppercase tracking-[0.14em] text-ft-muted">
                {translate("安全 · 密码更新")}
              </div>
              <div className="ft-login-rule-warning mt-6 h-[2px] w-12 rounded-full" />
            </div>
          ) : (
            <div aria-hidden="true" className="mt-8 hidden max-w-[340px] lg:block">
              <div className="font-mono text-[11px] font-semibold uppercase tracking-[0.14em] text-ft-muted">
                {step === 'instance'
                  ? translate("桌面客户端 · 步骤 01")
                  : translate("桌面客户端 · 步骤 02")}
              </div>
              <div className="mt-3 flex items-center gap-3 text-[12px] font-medium">
                <span
                  className={
                    step === 'instance' ? 'text-ft-primary' : 'text-ft-secondary'
                  }
                >
                  
                  {translate("01 连接实例")}
                </span>
                <span className="relative h-px flex-1 bg-ft-border-strong">
                  <span
                    className={`absolute top-1/2 h-1.5 w-1.5 -translate-y-1/2 rounded-full bg-ft-accent transition-all duration-300 ${
                      step === 'instance' ? 'left-0' : 'left-full -translate-x-full'
                    }`}
                  />
                </span>
                <span
                  className={
                    step === 'credentials' ? 'text-ft-primary' : 'text-ft-muted'
                  }
                >
                  
                  {translate("02 账号登录")}
                </span>
              </div>
              <div className="ft-login-rule-accent mt-6 h-[2px] w-12 rounded-full" />
            </div>
          )}
        </section>

        {/* Right elevated form card */}
        <section className="mx-auto w-full max-w-[420px] lg:mx-0">
          <ServerCompatNotice variant="inline" />
          <div className="ft-login-card rounded-[20px] border border-ft-border p-7 backdrop-blur-md sm:p-8">
            <div key={formMode} className="ft-login-step-enter">
              {mustChangePassword ? (
                <>
                  <div className="mb-5">
                    <h2 className="text-[22px] font-semibold tracking-[-0.02em] text-ft-primary">
                      
                      {translate("修改临时密码")}
                    </h2>
                  </div>
                  <form onSubmit={(e) => void handleChangePassword(e)} className="space-y-4">
                    <div className="ft-login-notice-warning flex items-start gap-2 rounded-xl border bg-ft-warning-bg px-3 py-2.5 text-ft-meta text-ft-secondary">
                      <ShieldCheck className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ft-warning" />
                      <span>{translate("新密码至少 8 位，且不能与临时密码相同。")}</span>
                    </div>
                    <PasswordInput
                      label={translate("临时密码")}
                      value={currentPassword}
                      onChange={setCurrentPassword}
                      placeholder={translate("输入临时密码")}
                      autoComplete="current-password"
                      disabled={loading}
                      required
                    />
                    <PasswordInput
                      label={translate("新密码")}
                      value={newPassword}
                      onChange={setNewPassword}
                      placeholder={translate("至少 8 位")}
                      autoComplete="new-password"
                      disabled={loading}
                      required
                    />
                    <PasswordInput
                      label={translate("确认新密码")}
                      value={confirmPassword}
                      onChange={setConfirmPassword}
                      placeholder={translate("再次输入新密码")}
                      autoComplete="new-password"
                      disabled={loading}
                      required
                    />
                    {displayError && <FormNotice>{displayError}</FormNotice>}
                    <button type="submit" disabled={loading} className={primaryButtonClass}>
                      {loading && <Loader2 className="h-4 w-4 animate-spin" />}
                      <span>{translate("修改密码")}</span>
                    </button>
                  </form>
                </>
              ) : step === 'instance' ? (
                <>
                  <div className="mb-5">
                    <h2 className="text-[22px] font-semibold tracking-[-0.02em] text-ft-primary">
                      
                      {translate("连接实例")}
                    </h2>
                    <p className="mt-1 text-ft-meta text-ft-secondary">
                      
                      {translate("输入你的 FlareTune 实例地址")}
                    </p>
                  </div>
                  <form onSubmit={(e) => void handleCheckInstance(e)} className="space-y-4">
                    <label className="block space-y-1.5">
                      <span className="text-ft-nav font-medium text-ft-primary">{translate("实例地址")}</span>
                      <div className="relative">
                        <Globe className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-ft-muted" />
                        <input
                          type="text"
                          inputMode="url"
                          autoComplete="url"
                          required
                          autoFocus
                          spellCheck={false}
                          value={instanceUrl}
                          onChange={(e) => setInstanceUrl(e.target.value)}
                          placeholder="https://music.example.com"
                          className={inputClass}
                        />
                      </div>
                    </label>
                    {displayError && <FormNotice>{displayError}</FormNotice>}
                    <button type="submit" disabled={checking} className={primaryButtonClass}>
                      {checking && <Loader2 className="h-4 w-4 animate-spin" />}
                      <span>{checking ? translate("正在检查实例…") : translate("检查并继续")}</span>
                    </button>
                  </form>
                </>
              ) : (
                <>
                  <div className="ft-login-inset flex items-center gap-3 rounded-xl border border-ft-border px-3.5 py-2.5">
                    <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-ft-border bg-ft-surface text-ft-secondary">
                      <Globe className="h-4 w-4" />
                    </div>
                    <div className="min-w-0 flex-1">
                      <div
                        className="truncate text-ft-nav font-medium text-ft-primary"
                        title={confirmedOrigin}
                      >
                        {formatInstanceHost(confirmedOrigin)}
                      </div>
                      <div className="mt-0.5 flex items-center gap-1.5 text-ft-meta text-ft-success">
                        <span className="h-1.5 w-1.5 rounded-full bg-ft-success" />
                        
                        {translate("实例可用")}
                      </div>
                    </div>
                    <button
                      type="button"
                      onClick={handleChangeInstance}
                      disabled={loading || checking}
                      className="inline-flex shrink-0 items-center gap-1 rounded-lg px-2.5 py-1.5 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-60"
                    >
                      
                      {translate("更换")}
                    </button>
                  </div>

                  <form onSubmit={(e) => void handleSubmit(e)} className="mt-5 space-y-4">
                    <label className="block space-y-1.5">
                      <span className="text-ft-nav font-medium text-ft-primary">{translate("用户名")}</span>
                      <div className="relative">
                        <UserRound className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-ft-muted" />
                        <input
                          type="text"
                          autoComplete="username"
                          required
                          autoFocus
                          spellCheck={false}
                          value={username}
                          onChange={(e) => setUsername(e.target.value)}
                          placeholder={translate("输入用户名")}
                          className={inputClass}
                        />
                      </div>
                    </label>
                    <PasswordInput
                      label={translate("密码")}
                      value={password}
                      onChange={setPassword}
                      placeholder={translate("输入密码")}
                      autoComplete="current-password"
                      disabled={loading}
                      required
                    />
                    {displayError && <FormNotice>{displayError}</FormNotice>}
                    <button
                      type="submit"
                      disabled={loading || googleLoading || googleAwaiting}
                      className={primaryButtonClass}
                    >
                      {loading && <Loader2 className="h-4 w-4 animate-spin" />}
                      <span>{translate("登录")}</span>
                    </button>
                  </form>

                  {googleProbeFailed && (
                    <div className="ft-login-inset mt-4 flex items-center justify-between gap-2 rounded-xl border border-ft-border px-3 py-2 text-ft-meta text-ft-secondary">
                      <span>{translate("无法检测 Google 登录状态")}</span>
                      <button
                        type="button"
                        onClick={() => void probeGoogleStatus(confirmedOrigin)}
                        className="shrink-0 rounded-md px-2 py-1 text-ft-primary transition-colors hover:bg-ft-hover"
                      >
                        
                        {translate("重试")}
                      </button>
                    </div>
                  )}

                  {(googleAwaiting || showGoogleButton || showGoogleUpgradeHint) && (
                    <div className="mt-5 flex items-center gap-3 text-ft-meta text-ft-muted">
                      <span className="h-px flex-1 bg-ft-border" />
                      <span>{translate("或")}</span>
                      <span className="h-px flex-1 bg-ft-border" />
                    </div>
                  )}

                  {googleAwaiting ? (
                    <div className="ft-login-inset mt-5 space-y-3 rounded-xl border border-ft-border px-4 py-3.5">
                      <div className="flex items-center gap-2.5 text-ft-nav font-medium text-ft-primary">
                        <Loader2 className="h-4 w-4 shrink-0 animate-spin text-ft-primary" />
                        <span>{translate("正在等待浏览器完成 Google 登录")}</span>
                      </div>
                      <p className="text-ft-meta text-ft-secondary">
                        
                        {translate("完成授权后会自动返回 FlareTune")}
                      </p>
                      <div className="flex gap-2">
                        <button
                          type="button"
                          onClick={() => void reopenGoogleLogin()}
                          disabled={googleLoading}
                          className="flex h-9 flex-1 items-center justify-center rounded-xl border border-ft-border-strong bg-ft-surface text-ft-meta font-medium text-ft-primary shadow-sm transition-colors hover:bg-ft-hover disabled:opacity-60"
                        >
                          
                          {translate("重新打开浏览器")}
                        </button>
                        <button
                          type="button"
                          onClick={cancelGoogleLogin}
                          className="flex h-9 flex-1 items-center justify-center rounded-xl border border-ft-border text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
                        >
                          
                          {translate("取消")}
                        </button>
                      </div>
                    </div>
                  ) : (
                    <>
                      {showGoogleButton && (
                        <button
                          type="button"
                          onClick={() => void startGoogleLogin(confirmedOrigin)}
                          disabled={loading || googleLoading}
                          className={`${secondaryButtonClass} mt-5`}
                        >
                          {googleLoading ? (
                            <Loader2 className="h-4 w-4 animate-spin" />
                          ) : (
                            <GoogleBrandMark className="h-4 w-4" />
                          )}
                          <span>{translate("使用 Google 继续")}</span>
                        </button>
                      )}
                      {showGoogleUpgradeHint && (
                        <p className="ft-login-inset mt-5 rounded-xl border border-ft-border px-3.5 py-2.5 text-ft-meta text-ft-secondary">
                          
                          {translate("当前实例服务端版本较旧，暂不支持桌面端 Google 登录。请先升级服务端，或使用账号密码登录。")}
                        </p>
                      )}
                    </>
                  )}
                </>
              )}
            </div>
          </div>
          <ClientUpdateControl variant="footer" />
        </section>
      </div>
    </div>
  );
}
