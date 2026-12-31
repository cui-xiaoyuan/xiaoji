<div align="center">
  <h1>小记 · Xiaoji</h1>
  <p><strong>用一句话记下生活，再用自己的话找回来。</strong></p>
  <p>Android 8.0+　·　ARM64　·　Kotlin / Jetpack Compose　·　中文语音</p>
  <p><a href="https://github.com/cui-xiaoyuan/xiaoji/releases/latest">下载 APK</a>　·　<a href="#安装与体验">安装步骤</a>　·　<a href="docs/SETUP.md">语音模型与构建</a>　·　<a href="memory/README.md">自托管服务</a>　·　<a href="SECURITY.md">隐私与安全</a></p>
</div>

> “大肥鱼，帮我记一下，备用钥匙放在玄关第二个抽屉。”
>
> “大肥鱼，备用钥匙放哪儿了？”

小记把语音记事、查找和提醒放在同一部手机上。配置语音模型后，唤醒、端点检测和语音转文字在手机上运行。没有 AI 密钥时仍可在本机记事。要使用云端整理、问答或自托管同步，请先阅读[数据流说明](SECURITY.md)。

## 4.0 · 看清小记听到了什么

说「大肥鱼，你能做什么」试试。首页下方显示本轮识别文字和回答，有纠正时另列纠正结果。长回答可滑动查看。等待追问时保留上一轮，结束后清空。唤醒历史和已保存笔记仍按原设置处理。

打开应用后，直接喊「大肥鱼」。角色耳边的波纹随声音变化，星光表示笔记已进入本机队列。右上角齿轮可查看语音状态和记录。首页固定浅色，移除了打字和点击说话入口。

| 等待唤醒 | 对话字幕 | 管理提醒和待办 |
|:---:|:---:|:---:|
| ![大肥鱼首页](docs/screenshots/home.png) | ![查看本轮识别和回复](docs/screenshots/answer.png) | ![给薄荷浇水的重复提醒和待办](docs/screenshots/reminders.png) |
| **边走边补购物清单** | **查看周报和依据** | **核对唤醒历史** |
| ![勾选已买的牛奶，继续添加物品](docs/screenshots/shopping.png) | ![周报中的训练、睡眠和饮食摘要](docs/screenshots/insights.png) | ![对照识别原文、处理过程和回复](docs/screenshots/wake-log.png) |

以上界面由 Compose 测试使用虚构数据生成。完整的跨记录报告和部分查询需要先准备自己的记忆库。

## 先记下，再同步

说「记一下」就能先存到手机。配置 AI 后，普通陈述也能自动判断是否值得记录。「已记下」表示已存到手机，在「全部记录」中可以查看待同步项。未绑定服务器时笔记留在本机。识别和意图判断可能出错，可到「设置 → 全部记录」核对。

| 设置与管理 | 核对画像变化 | 对照多天记录 |
|:---:|:---:|:---:|
| ![设置中的管理入口](docs/screenshots/settings.png) | ![对照原画像与近期偏好](docs/screenshots/portrait-review.png) | ![核对一项新习惯](docs/screenshots/portrait-review-small.png) |

- **问日常问题**　公共问题查网页，个人问题查正式记忆库。没有依据时会提示，默认简短作答。想听更多可以接着问「具体说说」。播报时可以说「停」「等一下」或直接追问，外放回声可能影响识别。
- **整理笔记**　在「设置 → 个人记忆助手」按需开启 AI 整理与分类。整理结果未通过本机检查时，保留本机整理的内容。已保存的笔记如果仍有关键歧义，在启用个人问答、连续对话并同步成功后，可能追问一次具体含义。
- **查自己的记录**　自托管用户绑定设备后，可以问「我这周睡得怎么样」，再问「跟上周比呢」。开启本地记忆后，应用还会比较近期记录和已有画像。新习惯、偏好变化与冲突建议由本人核对后更新，旧记录保留。

**使用范围**　公开 APK 可明确记事、设置提醒，配置密钥后可识别意图和查网页。后台 AI 整理、上传及个人档案问答需要绑定自托管服务，当前绑定工具仅支持自行构建的调试版。

公开版的智能语音复核、AI 整理与分类、结合记忆库回答默认关闭。[了解设置与数据流](docs/SETUP.md#40-对话设置)

| 正在聆听 | 调整插话和复核 |
|:---:|:---:|
| ![耳边的声音波纹](docs/screenshots/listening.png) | ![对话与识别设置](docs/screenshots/conversation.png) |

## 语音记录

可以直接连说「大肥鱼，帮我记一下蓝色的杯子放在书架上」。也可以只喊「大肥鱼」，听到短提示音后再说。提示音表示正在收音，保存结果会另外反馈。安静时段会省略唤醒提示音。

说到「帮我记一下」或「第一组」时可以稍作停顿。等待时间取决于语音检测和已识别的文字。遇到漏唤醒可以立即再喊一次。沿用原有模型和设置，建议保留唤醒复核。

## 可以怎么用

| 想做什么 | 试着说 |
| --- | --- |
| 随手记事 | 记一下，今天给薄荷浇水了 |
| 查找和追问 | 我这周睡得怎么样？那上周呢？ |
| 添加提醒 | 十分钟后提醒我喝水。每周五上午九点提醒我开会 |
| 连续记录 | 新建购物清单。加上牛奶、面包。买到了牛奶。结束任务 |
| 修改内容 | 刚才说错了……。补充一下……。撤销刚才那次修改 |
| 回顾记录 | 总结一下我这周的情况 |

支持购物、训练和分段日记。可在设置中进入「提醒与待办」「连续任务」「分析与画像」或「唤醒历史」。默认安静时段为 22:00 至次日 07:00。**安静时段仍可唤醒和记录**，不等同于关闭麦克风。

## 安装与体验

1. 在 [Releases](https://github.com/cui-xiaoyuan/xiaoji/releases/latest) 下载签名 APK 和校验文件。需要 Android 8.0 或以上的 ARM64 真机。公开版包名为 `com.incxy.xiaoji.community`，数据与其他包名的应用隔离。
2. **打开右上角设置**，在「语音助手」中授权麦克风。未部署语音模型时可先查看提醒与待办。提醒请允许通知，精确定时还取决于系统授权和后台策略。
3. **要语音唤醒，请另装模型**。按[模型部署指南](docs/SETUP.md#给手机安装语音模型)使用电脑和 USB 复制约 257 MiB 的文件。打开小记，允许麦克风，按需开启悬浮窗。说「大肥鱼」后可接着说内容。
4. **可选配置**。需要 AI 时，在设置的 DeepSeek 区域填写模型名称和自己的 API 密钥。公开 APK 默认没有绑定任何记忆服务器。需要同步时请查看[自托管与设备绑定](memory/README.md)，现有绑定工具需要自行构建调试版。

> 切换 APK 签名或卸载应用可能导致本机记录丢失。升级前先确认包名、签名及备份。请勿把小记作为重要事项的唯一提醒方式。

## 从源码运行

准备 JDK 17、Android SDK 35 和 Python 3.11+。仓库包含 Gradle 8.9 Wrapper、Android 工程以及构建引用的本地 AAR、JAR 与 ARM64 原生库。

```bash
git clone https://github.com/cui-xiaoyuan/xiaoji.git
cd xiaoji
./gradlew :app:assembleDebug :app:testDebugUnitTest
(cd memory && python3 -B -m unittest discover && python3 -B -c 'import test_voice; test_voice.test_append_and_retry()')
```

调试包生成在 `app/build/outputs/apk/debug/app-debug.apk`。仅编译和运行以上测试不需要接入手机、下载模型或提供真实账号。

| 路径 | 内容 |
| --- | --- |
| [app/src/main](app/src/main) | Compose 界面、语音引擎、提醒、记事、档案问答与分析 |
| [app/src/test](app/src/test) · [app/src/androidTest](app/src/androidTest) | 本地单元测试、演示截图和设备探针 |
| [memory](memory) | 可选 Python 服务、SQLite 表结构、网关、备份和部署模板 |
| [tools](tools) · [deploy.sh](deploy.sh) | 模型下载与校验、合成测试音频以及安装脚本 |

[版本记录](CHANGELOG.md) · [第三方组件及许可证](docs/THIRD_PARTY.md) · [构建与排错](docs/SETUP.md)
