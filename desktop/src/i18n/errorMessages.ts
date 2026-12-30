import type { MessageKey } from './messages/en';
import { t } from './index';
import { GENERIC_ERROR_KEY } from './keys';

/** Stable IPC / server error codes mapped to localized message keys. */
export const ERROR_CODE_KEYS: Record<string, MessageKey> = {
  PREVIEW_MODE: '当前处于纯浏览器预览模式，该操作仅在 Tauri 桌面端可用。',
  PREVIEW_MODE_MAIN: '当前处于纯浏览器预览模式，该操作仅在 Tauri 桌面端可用。',
  PREVIEW_MODE_INSTANCE: '当前处于纯浏览器预览模式，请通过 Tauri 桌面端连接 FlareTune 实例。',
  PREVIEW_MODE_GOOGLE: '当前处于纯浏览器预览模式，请通过 Tauri 桌面端发起 Google 登录。',
  IMAGE_SIZE_INVALID: '封面图片大小不能超过 10 MB',
  IMAGE_TYPE_UNSUPPORTED: '仅支持 JPG、PNG 或 WebP 图片',
  COVER_UPLOAD_PATH_INVALID: '封面上传返回路径无效',
  AUDIO_OUTPUT_UNAVAILABLE: '音频输出设备不可用',
  GOOGLE_UNAVAILABLE: '实例的 Google 登录暂不可用，请检查服务端配置',
  GOOGLE_FAILED: 'Google 登录校验失败，请重新发起登录',
  RATE_LIMITED: '尝试次数过多，请稍后再试',
  GOOGLE_LOGIN_FAILED: 'Google 登录失败，请重试',
  GOOGLE_SESSION_MISSING: '登录会话已失效，请重新发起 Google 登录',
  INVALID_REQUEST: '请输入实例地址',
  API_ERROR: '请求失败，请稍后重试',
  AUDIO_CACHE_ERROR: '音频缓存异常，请重试',
  AUDIO_DECODE_ERROR: '音频解码失败，请尝试其他音源',
  AUDIO_ENGINE_STOPPED: '音频引擎已停止，请重新启动播放',
  FORBIDDEN: '没有权限执行此操作',
  INVALID_RESPONSE: '服务器返回的数据无效',
  INVALID_URL: '链接地址无效',
  LOOPBACK_ERROR: '本地登录回调失败，请重试',
  NETWORK_ERROR: '网络连接失败，请检查网络后重试',
  NOT_FOUND: '未找到请求的内容',
  OPEN_FAILED: '打开文件失败，请重试',
  PARSE_ERROR: '数据解析失败',
  PLAYBACK_STATE_SAVE_FAILED: '播放状态保存失败',
  STREAM_HTTP_ERROR: '音频流加载失败',
  UNAUTHORIZED: '登录状态已失效，请重新登录',
  UNSUPPORTED: '当前不支持此操作',
  WINDOW_ERROR: '窗口操作失败',
  WINDOW_NOT_FOUND: '目标窗口不存在',
  IPC_ERROR: GENERIC_ERROR_KEY,
  UNKNOWN_ERROR: GENERIC_ERROR_KEY,
};

export interface LocalizedError {
  code: string;
  message: string;
  messageKey: MessageKey;
  params?: Record<string, string | number>;
  status?: number;
  detail?: string;
}

/** Re-localize a stored IPC error at render time so error states track language switches. */
export function describeError(
  raw: { code?: string; message?: string; status?: number } | null | undefined,
  fallback: MessageKey
): string {
  return raw ? localizeError(raw, fallback).message : t(fallback);
}

/** Never surfaces raw Rust / server technical strings as the primary UI message. */
export function localizeError(
  raw: { code?: string; message?: string; status?: number },
  fallback?: MessageKey
): LocalizedError {
  const code = raw.code || 'UNKNOWN_ERROR';
  const mapped = ERROR_CODE_KEYS[code];
  const messageKey: MessageKey =
    mapped ??
    (typeof raw.status === 'number'
      ? '请求失败（{p0}）'
      : fallback ?? GENERIC_ERROR_KEY);
  const params =
    messageKey === '请求失败（{p0}）' && typeof raw.status === 'number'
      ? { p0: raw.status }
      : undefined;
  return {
    code,
    message: t(messageKey, params),
    messageKey,
    params,
    status: raw.status,
    detail: raw.message && !mapped ? raw.message : undefined,
  };
}
