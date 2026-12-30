# FlareTune Desktop

Windows 桌面端音乐客户端（Tauri 2 + React 18 + TypeScript + Zustand + Tailwind CSS），定位为纯消费型听歌与轻量高频管理，基础体验与 Android / Web 对齐。

## 开发

```bash
npm install
npm run dev          # 仅前端（Vite，端口 1420）
npm run tauri dev    # 启动桌面端
```

## 验证

```bash
npm run typecheck
npm run lint
npm run test
npm run build
cd src-tauri && cargo check && cargo test
```

## 文档

- [需求与验收](../../docs/desktop/Product-Spec.md)
- [设计规范](../../docs/desktop/Design.md)
- [数据合同](../../docs/desktop/Data-Contract.md)
- [开发手册](../../docs/desktop/Development.md)
