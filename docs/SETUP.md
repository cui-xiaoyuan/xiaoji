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
bash deploy.sh "$HOME/Downloads/xiaoji-4.0-arm64-v8a.apk"
```

4. 脚本使用 `adb install -r`，再将模型放进 `/sdcard/Android/data/com.incxy.xiaoji.community/files/models/`。完成后手动打开小记，在设置的「本机模型文件」查看路径，允许麦克风和所需权限。离开调试环境后可关闭 USB 调试。

| 子目录 | 作用 | 文件 |
| --- | --- | --- |
| kws | 识别「大肥鱼」 | encoder、decoder、joiner、tokens.txt、keywords.txt |
| vad | 判断语句停顿 | silero_vad.onnx |
| asr | 离线转写 | model.int8.onnx、tokens.txt |
| embedding | 兼容旧版部署，对话不再使用 | model_quantized.onnx、vocab.txt、tokenizer_config.json |

模型来自[上游项目](THIRD_PARTY.md)。下载程序按 [SHA-256 清单](../tools/models.json)验证每个文件。网络中断时重新运行即可跳过已完成的文件。若校验不符，请核对来源，不要跳过验证。手动准备时保持目录和文件名一致。验证清单也可用于离线检查。

## 4.0 对话设置

首页右上角齿轮进入设置。首次请在「语音助手」中授权麦克风。在首页说「大肥鱼，你好」可测试本地回应。结束对话后字幕自动清空。关闭连续对话且静音时保留约五秒。角色闭眼表示服务未启动，出现感叹号时请查看设置中的错误提示。

安装语音模型后，在设置中填写自己的 DeepSeek API 密钥。官方地址默认使用 `deepseek-flash`，旧的 `deepseek-chat` 在读取时自动兼容。点击「检测连接」会使用固定示例提问和搜索，可能计费，记忆库只检查绑定状态。

- **联网**　公共问题查网页，个人问题只查绑定的正式档案。不搜索手机副本。关闭「允许联网搜索」可阻止网页查询。搜索失败、密钥无效和结果为空会分别提示。明确说「记一下」可以让包含问句的笔记更容易识别。
- **插话**　开启「直接插话」即可，和「连续对话」可以分别设置。回答时说「停」结束，或说「等一下」等它停下再追问。也可直接问「那明天呢」。外放回声较强时可降低音量。需要改笔记请单独唤醒。
- **英文名**　在「个人词库」中填写听到的词和正确英文名，或说「我刚才说的是 DeepSeek，不是迪普西克」，核对后说「确认学习」。识别不正确时可移除条目。
- **智能语音复核**　默认关闭。打开后可将疑似英文问句的音频发给官方识别接口，可能计费。网络异常时继续使用本地识别。查看「唤醒历史」核对原始识别、纠正和搜索步骤。

### 个人记忆助手

公开版出厂没有 API 密钥和记忆库地址。首次使用可先部署语音模型，在本机试用记事和提醒。需要 AI 时再填写自己的密钥。配置密钥后，普通输入会交由模型判断是记事、闲聊、查档案还是查网页，可能产生费用。关闭整理不影响意图判断。没有密钥时可说「记一下」明确保存。

| 开关 | 开启后的行为 |
| --- | --- |
| AI 整理与分类 | 绑定后，队列中符合发送条件的新笔记会提交给配置的 AI 服务断句、整理和分类。失败时仍保留本机处理结果 |
| 结合记忆库回答 | 需要已绑定的自托管服务。按问题选取相关内容用于回答。与整理同时开启时，个别含义不清的记录可能额外查阅相关背景 |
| 智能语音复核 | 对部分转写的疑难英文问句复核语音，默认关闭 |

需要绑定服务时请阅读[服务与设备配置](../memory/README.md)。公开发行包可以独立运行，但当前绑定脚本只支持自行编译的调试包。不要在装有重要记录的发行包上尝试切换签名。

## 开发调试

准备 JDK 17 和 Android SDK Platform 35、Build Tools 35.0.0。设置 ANDROID_HOME，或在本地 local.properties 中填写 sdk.dir。首次构建需要联网获取 Gradle 和依赖。Windows 可使用 gradlew.bat。

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
python3 tools/models.py
bash deploy.sh
```

无参数的 deploy.sh 使用本地调试 APK。自行构建的调试包与正式发布包签名不同，不能直接互相覆盖。如需同时调试，请使用另一部测试设备。执行 `./gradlew :app:assembleRelease` 生成未签名 APK，发布者须另用自己的密钥签名。

## 验证唤醒和收音

使用原有模型，先在设置里保留「唤醒复核」。在非安静时段单独喊「大肥鱼」，等短提示音时就可以开口。也可以直接连说「大肥鱼，帮我记一下测试杯在书架上」。在「帮我记一下」后短暂停顿再继续，检查「设置 → 全部记录」是否保留了后半句。实际记事会保存内容，建议使用独立测试环境。

## 排错

- **唤醒无响应**　检查麦克风授权、模型路径、语音服务以及系统后台限制。麦克风授权后重新打开应用。
- **只有文字，没有朗读**　先检查安静时段、系统中文 TTS 引擎和语音助手音量。
- **查找不到同步记录**　未绑定时只有本机数据。确认自托管服务已部署，分别完成写入和只读镜像绑定。
- **安装提示签名不一致**　请先确认已安装版本的来源，不要直接卸载有数据的应用。
