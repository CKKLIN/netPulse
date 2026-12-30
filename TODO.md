# MUERZHI  扒手 待办事项 (TODO)

## 1. 微信视频号加密视频自动获取 `decodeKey`
- **背景**：微信视频号视频流（`finder*.video.qq.com/.../stodownload?encfilekey=...`）仅加密前 128 KB，当前已实现输入 `decodeKey` 后的 ISAAC-64 + XOR 解密与播放/保存功能。
- **待解决**：手机端微信获取 `decodeKey` 的元数据接口走 MMTLS 私有长连接与严格证书校验，常规 HTTP 代理无法直接获取 `decodeKey`。
- **后续方向**：调研在合规测试/Root 环境或配合外部脚本自动注入/提取 `decodeKey`，实现全自动解密预览。

## 2. 抖音等应用开启抓包后提示「网络错误」排查与优化
- **现象**：启动 MUERZHI  扒手 抓包后，抖音提示网络错误。
- **相关模块**：`rust-core/src/proxy.rs`、`rust-core/src/cert.rs`、`rust-core/src/pipeline.rs`、`MuerzhiVpnService.kt`。
