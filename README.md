# MUERZHI  扒手

高性能、低资源占用的安卓网络抓包软件（**Rust 原生内核 + Kotlin/Jetpack Compose UI**）。

## 目录结构

- `rust-core/`：Rust 高性能数据面内核
  - `src/cert.rs`：Root CA 生成与 LRU 缓存的动态域名证书签发
  - `src/storage.rs`：有界内存索引 + 流式磁盘 Slab 存储（防止大 Body 导致 OOM）
  - `src/pipeline.rs`：可扩展的 `TrafficInterceptor` 拦截器与域名旁路/阻断规则
  - `src/proxy.rs`：异步 `tokio` HTTP/HTTPS MITM 与零拷贝直通代理
  - `src/lib.rs`：`MuerzhiEngine` 与 Android JNI 绑定
- `android/`：Android 客户端工程（Kotlin + Jetpack Compose + `VpnService`）

## 编译与测试

### 1. 运行 Rust 内核测试
```bash
cd rust-core
cargo test
```

### 2. 编译 Android `.so` 动态库（需安装 Android NDK 与 `aarch64-linux-android` target）
```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk
cd rust-core
cargo ndk -t arm64-v8a -o ../android/app/src/main/jniLibs build --release
```

### 3. 编译 Android APK
```bash
cd android
./gradlew assembleDebug
```
