import { subscribeLanguage, t as translate } from '../../i18n';
import { Component, type ErrorInfo, type ReactNode } from 'react';

interface ErrorBoundaryProps {
  children: ReactNode;
}

interface ErrorBoundaryState {
  error: Error | null;
}

/** Last line of defense: keeps one render failure from blanking the whole window. */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { error: null };
  private unsubscribeLanguage: (() => void) | null = null;

  static getDerivedStateFromError(error: Error): ErrorBoundaryState {
    return { error };
  }

  componentDidMount() {
    this.unsubscribeLanguage = subscribeLanguage(() => this.forceUpdate());
  }

  componentWillUnmount() {
    this.unsubscribeLanguage?.();
    this.unsubscribeLanguage = null;
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('[flaretune] render error', error, info.componentStack);
  }

  render() {
    if (!this.state.error) return this.props.children;
    return (
      <div
        role="alert"
        className="flex h-full w-full flex-col items-center justify-center gap-4 bg-ft-base px-8 text-center text-ft-primary"
      >
        <div className="flex h-12 w-12 items-center justify-center rounded-2xl border border-ft-danger/35 bg-ft-danger-bg text-ft-danger">
          <span aria-hidden="true" className="text-xl font-bold">
            !
          </span>
        </div>
        <div className="space-y-1">
          <h1 className="text-ft-section font-medium">{translate("界面出现异常")}</h1>
          <p className="max-w-[420px] text-ft-body text-ft-secondary">
            
            {translate("当前窗口的界面渲染失败，播放不会因此停止。可以重新加载界面恢复。")}
          </p>
          <p className="max-w-[420px] truncate text-ft-meta text-ft-muted">
            {this.state.error.message}
          </p>
        </div>
        <button
          type="button"
          onClick={() => window.location.reload()}
          className="rounded-full bg-ft-accent px-4 py-2 text-ft-nav text-ft-accent-fg transition-colors hover:bg-ft-accent-hover"
        >
          
          {translate("重新加载")}
        </button>
      </div>
    );
  }
}
