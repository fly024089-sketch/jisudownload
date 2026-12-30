# 极速下载 (JisuDownload)

Android 多引擎下载器：磁力链接、种子文件、HTTP 直链，自动选择最快下载方式。

## 功能

- **BitTorrent 引擎**：基于 libtorrent（libtorrent4j），支持 DHT / PeX / LSD / uTP / UPnP、顺序下载、头尾分片优先
- **磁力增强**：自动补 40+ 公共 Tracker（含 HTTP/HTTPS/TCP，绕开 UDP 封锁），解决无 Tracker 磁力链接找不到节点的问题
- **HTTP 多线程分段下载**：IDM 式 4–32 线程分段，失败自动重试
- **公开资源搜索**：内置 Internet Archive + Wikimedia Commons 搜索
- **自定义索引库**：用户可添加自己的 JSON 搜索接口（`{q}` 占位符），内置 Gutenberg / Openverse 预设
- 底部三栏导航：搜索 / 下载 / 设置；实时速度曲线、进度、剩余时间
- Android 8.0+（API 26），arm64-v8a + armeabi-v7a

> 仅用于公开 / 开源授权内容的下载。

## 构建

手动构建（不依赖 Gradle 插件下载）：

```bash
bash manual/build.sh
```

需要 JDK 17 + Android SDK（platform 35、build-tools 35），以及
`manual/deps/` 下的 libtorrent4j 2.0.5-24 三个 jar
（`libtorrent4j`、`libtorrent4j-android-arm64`、`libtorrent4j-android-arm`，
可从 Maven Central 下载）。构建脚本路径按本机环境修改。

也可以用 Gradle / Android Studio 打开（`app/build.gradle`）。

## 许可证

MIT，见 [LICENSE](LICENSE)。libtorrent / libtorrent4j 遵循其各自许可证。
