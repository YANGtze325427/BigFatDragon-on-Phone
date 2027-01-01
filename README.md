# BigFatDragon on Phone (ChatGPT)

> I highly recommend using AI to read this and help you set it up, because even the author is completely lost when looking at the AI-written README.

**1.0 · Author: [bilibili @楊光彩虹小白马](https://space.bilibili.com/zh-Hans/3493295630059663)**

An interactive little dragon that floats on your Android screen, and a self-hosted tool for remote phone assistance.

<img src="docs/pet-demo.gif" alt="BigFatDragon on a real Android phone: poke, throw, fall and bounce" width="360">

## Features
- Floating desktop pet: poke its belly, drag it into place, pick it up, throw it, let gravity pull it down, watch it bounce, or double-tap it to open your dot in ChatGPT.
- When the AI taps or swipes, the big dragon girl appears at the previous gesture's endpoint, grabs BigFatDragon by its hair tuft, and drags it to the actual touch point. For a known sequence of taps, the controller can send all coordinates with `taps`; the dragon girl keeps her grip, taps each point as she passes it, and releases only at the end.
- If the controller needs you to tap something yourself, it requests one haptic alert via `attention`, with the instruction in `text`.
- Outside the dot chat, messages relayed by the controller with `bubble` (text and actual message ID) appear as stacked message bubbles; tap each × to dismiss it. Matching ChatGPT dot notifications can also be shown when Android delivers them.
- Compete for the longest airborne throwing combo on the [global leaderboard](https://dafeilong-leaderboard.dragon-125d873528.workers.dev/). Choose your nickname in the app to enter your best score.
- Double-tap BigFatDragon to open your dot and say something, and it'll complain about how you've been playing with it 😭. Every five minutes it gathers evidence of your crimes and goes looking for the culprit to complain to.
- Connect to your registered phone through your own Cloudflare Workers relay and use the cloud client while your computer is off. It supports launching apps, screenshots, UI elements, gestures, text input, OCR, and shared files you've granted access to. Basically, it lets your dot control your phone directly. I don't understand all the dragon-speak the AI wrote above either, but it looked pretty advanced, so I left it there for your AI to read.
- Manage your own device registration, signing keys, and controller credentials. You can stop remote assistance and revoke permissions in your phone's system settings. Basically, if you're done playing, just turn off Accessibility.

## Project structure
- `android/`: Android app and test board, animation assets, and unit tests.
- `relay/`: Cloudflare Worker, Durable Object, and web controller.
- `cloud/`: Python controller, MCP integration, and pet interaction logs.
- `tools/`: Local build and deployment helper scripts.

## Build

Requires JDK 17 or 21, Android SDK 36 and Build Tools 36.0.0, Node.js 22, and Python 3.10+. The minimum supported Android version is Android 11; Android 13/14+ provides the full touch and screenshot experience. Run:

```powershell
.\android\gradlew.bat -p android :app:assembleDebug :practice:assembleDebug :app:testDebugUnitTest
python -X utf8 -m unittest discover -s cloud -v
Push-Location relay
npm ci
node --test test.mjs
Pop-Location
```

Debug builds are for local testing. For release installation and device registration, follow the self-hosting guide below.

## Self-hosting

See the [self-hosting guide](https://github.com/YANGtze325427/BigFatDragon-on-Phone/blob/main/docs/SELF-HOST.md). Or just ask your AI, because this README was written by AI too. You didn't think the author actually knew how to do all this, did you? If there's a bug, ask your AI to fix it first. Opening an issue just means another AI will fix it and burn through the author's quota. How could you bring yourself to do that? 😭 Please be a good person, get your own AI to fix it, and share the fix with everyone. Thanks, meow!

## License
The project's original code and included original artwork are released under the [GNU AGPL v3](LICENSE). See [NOTICE](NOTICE) for third-party licenses. If you modify and distribute the software, you must provide the corresponding source code; if you operate a modified version as a network service, you must also provide its users with the corresponding source code.

---

# 手机大肥龙 / BigFatDragon on Phone

> 我非常建议你们使用ai来阅读这个东西来帮你配置，因为就连作者看见ai写的readme也是一头雾水

**1.0 · 作者：[bilibili @楊光彩虹小白马](https://space.bilibili.com/zh-Hans/3493295630059663)**

一只会浮在 Android 屏幕上的可交互小龙，也是可自行部署的远程手机协助工具。

## 功能
- 悬浮桌宠：戳肚皮、拖动固定、拎起、抛飞、重力坠落、撞击回弹及双击打开 ChatGPT 里面的 dot。
- AI 点击或滑动时，大龙娘从上一次手势的终点出现，拎着大肥龙的呆毛把它拖到真实触点干活。 连续点击可通过 `taps` 一次提交坐标，龙娘全程抓着肥龙，逐点点击，最后才松爪。
- 真需要你亲手点一下时，AI 可以调用 `attention` 请求一次震动/触感提醒，text 填需要点的位置。
- 不在 Dot 聊天界面时，控制端以 `bubble` 同步实际消息内容和消息 ID，龙龙的气泡逐条堆积，每条右上角 × 单独关闭；如果 Android 收到对应的 ChatGPT 通知也会显示。
- 来挑战不落地连摔！在应用里选个昵称就能将最高 Combo 加入[全球排行榜](https://dafeilong-leaderboard.dragon-125d873528.workers.dev/)。
- 双击大肥龙打开dot说一句话还会和你诉苦被你怎么玩弄😭，每五分钟主动搜集一下罪行找罪魁祸首告状。
- 通过自己的 Cloudflare Workers 中继与已登记的手机连接，在电脑关机时使用云端客户端；支持应用启动、截图、控件、手势、输入、OCR 与用户授权的共享文件。反正就是能让dot直接操控你的手机，前面 AI 写的龙言龙语我也看不懂，看起来挺高级我就留着了，给你们的AI看吧。
- 自己掌握设备登记、签名和控制凭据；手机可以通过系统设置停止协助、撤销授权。反正就是不想玩了就把无障碍关了。

## 项目结构
- `android/`：Android 应用与验收板、动画资源、单元测试。
- `relay/`：Cloudflare Worker、Durable Object 和控制网页。
- `cloud/`：Python 控制端、MCP 接入与桌宠动作日志。
- `tools/`：本地构建与部署辅助脚本。

## 构建

需要 JDK 17 或 21、Android SDK 36 与 Build Tools 36.0.0、Node.js 22、Python 3.10+。应用最低 Android 11；Android 13/14+ 有完整触摸与截图效果。先运行：

```powershell
.\android\gradlew.bat -p android :app:assembleDebug :practice:assembleDebug :app:testDebugUnitTest
python -X utf8 -m unittest discover -s cloud -v
Push-Location relay
npm ci
node --test test.mjs
Pop-Location
```

调试构建用于本地测试。正式安装和设备登记按下方自托管配置操作。

## 独立部署

详见 [自托管配置](https://github.com/YANGtze325427/BigFatDragon-on-Phone/blob/main/docs/SELF-HOST.md)。或者你拿去问AI因为这个readme也是AI给我写的，你不会以为作者就会了吧？有bug先让AI给你修，扔issue也只是会变成另外一个AI来修还会消耗作者的额度你忍心吗😭，找自家AI修完做个好人扔出来嘛谢谢喵

## 许可
项目原创代码和随附原创美术资源按 [GNU AGPL v3](LICENSE) 发布；第三方许可见 [NOTICE](NOTICE)。修改并对外分发时须提供相应源码，修改后的网络服务也须向其用户提供相应源码。
