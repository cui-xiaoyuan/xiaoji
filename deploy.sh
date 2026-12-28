#!/bin/bash
# 小记 · 一键部署到手机（Mac）
set -e

PKG="com.incxy.xiaoji.community"
ROOT="$(cd "$(dirname "$0")" && pwd)"
APK="${1:-$ROOT/app/build/outputs/apk/debug/app-debug.apk}"
MODELS="$ROOT/models/deploy"
TARGET="/sdcard/Android/data/$PKG/files/models"

(cd "$ROOT" && python3 tools/models.py --check)
echo "== 1/4 检查设备"
echo "更新安装有可能触发系统自动恢复服务，部署前请确认环境。"
adb devices | grep -w "device" || {
  echo "没有找到已授权的设备，请检查 USB 调试";
  exit 1;
}

echo "== 2/4 安装 APK"
adb install -r "$APK"

echo "== 3/4 复制模型（约 257MB，需要一点时间）"
adb shell mkdir -p "$TARGET/kws" "$TARGET/asr" "$TARGET/vad" "$TARGET/embedding"
adb push "$MODELS/kws/." "$TARGET/kws/"
adb push "$MODELS/asr/." "$TARGET/asr/"
adb push "$MODELS/vad/." "$TARGET/vad/"

adb push "$MODELS/embedding/." "$TARGET/embedding/"
echo "== 4/4 模型已复制。请完成设备绑定后手动启动。"

echo "完成。首次打开请允许麦克风、通知、悬浮窗权限。"
