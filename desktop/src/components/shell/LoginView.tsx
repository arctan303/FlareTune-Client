import { FormEvent, useState } from 'react';
import { Loader2 } from 'lucide-react';
import { useAuthStore } from '../../stores/authStore';
import { BrandMark } from '../common/BrandMark';

export function LoginView() {
  const defaultBaseUrl = useAuthStore((s) => s.baseUrl);
  const loading = useAuthStore((s) => s.loading);
  const error = useAuthStore((s) => s.error);
  const login = useAuthStore((s) => s.login);
  const clearError = useAuthStore((s) => s.clearError);

  const [baseUrl, setBaseUrl] = useState(defaultBaseUrl || 'https://tune-dev.arcinks.com');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!username.trim() || !password || loading) return;
    await login(baseUrl, username, password);
  };

  return (
    <div className="flex flex-1 items-center justify-center px-6 py-10">
      <section className="ft-dialog-enter w-full max-w-[380px] rounded-2xl border border-ft-border-strong bg-ft-surface p-7 shadow-ft-popover backdrop-blur-xl">
        <div className="mb-6 flex items-center gap-3">
          <BrandMark className="h-8 w-8 shrink-0" />
          <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
            登录 FlareTune
          </h1>
        </div>

        <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
          <div className="space-y-1.5">
            <label htmlFor="ft-base-url" className="block text-ft-nav font-medium text-ft-secondary">
              实例地址
            </label>
            <input
              id="ft-base-url"
              type="url"
              required
              value={baseUrl}
              onChange={(e) => {
                setBaseUrl(e.target.value);
                if (error) clearError();
              }}
              placeholder="https://tune-dev.arcinks.com"
              className="h-10 w-full rounded-lg border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary placeholder-ft-muted outline-none transition-colors duration-160 focus:border-ft-primary/40 focus:bg-ft-input-focus"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="ft-username" className="block text-ft-nav font-medium text-ft-secondary">
              用户名
            </label>
            <input
              id="ft-username"
              type="text"
              required
              autoComplete="username"
              value={username}
              onChange={(e) => {
                setUsername(e.target.value);
                if (error) clearError();
              }}
              placeholder="输入用户名"
              className="h-10 w-full rounded-lg border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary placeholder-ft-muted outline-none transition-colors duration-160 focus:border-ft-primary/40 focus:bg-ft-input-focus"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="ft-password" className="block text-ft-nav font-medium text-ft-secondary">
              密码
            </label>
            <input
              id="ft-password"
              type="password"
              required
              autoComplete="current-password"
              value={password}
              onChange={(e) => {
                setPassword(e.target.value);
                if (error) clearError();
              }}
              placeholder="输入密码"
              className="h-10 w-full rounded-lg border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary placeholder-ft-muted outline-none transition-colors duration-160 focus:border-ft-primary/40 focus:bg-ft-input-focus"
            />
          </div>

          {error && (
            <div
              role="alert"
              className="rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-ft-meta text-red-500 dark:text-red-300"
            >
              {error.message}
            </div>
          )}

          <button
            type="submit"
            disabled={loading || !username.trim() || !password}
            className="mt-2 flex h-10 w-full items-center justify-center gap-2 rounded-lg bg-ft-accent text-ft-body font-medium text-ft-accent-fg transition-all duration-150 hover:bg-ft-accent-hover active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-45 disabled:active:scale-100"
          >
            {loading && <Loader2 className="h-4 w-4 animate-spin" />}
            <span>{loading ? '正在登录' : '登录'}</span>
          </button>
        </form>
      </section>
    </div>
  );
}
