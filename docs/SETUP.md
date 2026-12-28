# 安装、模型与构建

## 给手机安装语音模型

以下步骤适用于 macOS 或 Linux。下载[仓库源码](https://github.com/cui-xiaoyuan/xiaoji/archive/refs/heads/main.zip)并解压，或者使用 Git 克隆。在包含 `deploy.sh` 的目录打开终端。准备 Python 3.11+、curl 7.71+ 和 [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools)。手机开启 USB 调试并授权这台电脑。

1. 把 [Release](https://github.com/cui-xiaoyuan/xiaoji/releases/latest) 中的 APK 和 SHA256SUMS.txt 放在同一文件夹，在该文件夹中执行 `shasum -a 256 -c SHA256SUMS.txt`，确认结果为 OK。
2. 回到源码目录，下载、校验模型，并确认仅连接一台已授权的测试设备。

```bash
python3 tools/models.py
python3 tools/models.py --check
adb devices
```

3. 执行安装命令。把第二个参数换成下载的 APK 的实际路径，已经安装同一签名版本时可重复执行。

```bash
bash deploy.sh "$HOME/Downloads/xiaoji-2.9.1-wake-arm64-v8a.apk"
```

4. 脚本使用 `adb install -r`，再将模型放进 `/sdcard/Android/data/com.incxy.xiaoji.community/files/models/`。完成后手动打开小记，在设置的「本机模型文件」查看路径，允许麦克风和所需权限。离开调试环境后可关闭 USB 调试。

| 子目录 | 作用 | 文件 |
| --- | --- | --- |
| kws | 识别「大肥鱼」 | encoder、decoder、joiner、tokens.txt、keywords.txt |
| vad | 判断语句停顿 | silero_vad.onnx |
| asr | 离线转写 | model.int8.onnx、tokens.txt |
| embedding | 本地向量检索 | model_quantized.onnx、vocab.txt、tokenizer_config.json |

模型来自[上游项目](THIRD_PARTY.md)。下载程序按 [SHA-256 清单](../tools/models.json)验证每个文件。网络中断时重新运行即可跳过已完成的文件。若校验不符，请核对来源，不要跳过验证。手动准备时保持目录和文件名一致。验证清单也可用于离线检查。

## 开发调试

准备 JDK 17 和 Android SDK Platform 35、Build Tools 35.0.0。设置 ANDROID_HOME，或在本地 local.properties 中填写 sdk.dir。首次构建需要联网获取 Gradle 和依赖。Windows 可使用 gradlew.bat。

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
python3 tools/models.py
bash deploy.sh
```

无参数的 deploy.sh 使用本地调试 APK。自行构建的调试包与正式发布包签名不同，不能直接互相覆盖。如需同时调试，请使用另一部测试设备。执行 `./gradlew :app:assembleRelease` 生成未签名 APK，发布者须另用自己的密钥签名。

## 验证唤醒和收音

使用原有模型，先在设置里保留「唤醒复核」。在非安静时段单独喊「大肥鱼」，等短提示音时就可以开口。也可以直接连说「大肥鱼，帮我记一下测试杯在书架上」。在「帮我记一下」后短暂停顿再继续，检查最近记录是否保留了后半句。实际记事会保存内容，建议使用独立测试环境。

## 排错

- **点击说话无响应**　检查麦克风授权、模型路径、语音服务以及系统后台限制。麦克风授权后重新打开应用。
- **只有文字，没有朗读**　先检查安静时段、系统中文 TTS 引擎和语音助手音量。
- **查找不到同步记录**　未绑定时只有本机数据。确认自托管服务已部署，分别完成写入和只读镜像绑定。
- **安装提示签名不一致**　请先确认已安装版本的来源，不要直接卸载有数据的应用。
