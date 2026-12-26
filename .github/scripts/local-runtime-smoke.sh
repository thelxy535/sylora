#!/usr/bin/env bash
set -euo pipefail
out=app/build/reports/emulator
mkdir -p "$out"
app=com.companion.cc.debug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell svc wifi disable
adb shell svc data disable
classes=com.companion.cc.domain.inference.LocalRuntimeInstrumentedTest,com.companion.cc.ui.chat.LocalCompanionUiTest,com.companion.cc.data.theme.CharacterPortraitStoreTest,com.companion.cc.ui.chat.ImmersiveChatTest,com.companion.cc.ui.memory.MemoryRetrievalTraceScreenTest
classes+=,com.companion.cc.ui.home.ConversationMenuTest,com.companion.cc.ui.onboarding.GuideContentTest
classes+=,com.companion.cc.ui.memory.MemoryStoryEntryComposeTest,com.companion.cc.ui.memory.MemoryCapturePickerTest
classes+=,com.companion.cc.ui.settings.MaterialDialogTest,com.companion.cc.data.theme.BackdropDecodeTest
adb shell am instrument -w -r -e class "$classes" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/results.txt"
adb logcat -d -s LocalRuntimePerf:I > "$out/performance.txt"
for image in library portrait immersive dynamic; do
  adb exec-out run-as "$app" cat "files/$image.png" > "$out/$image.png"
done
grep -F 'OK (42 tests)' "$out/results.txt"
if grep -E 'INSTRUMENTATION_STATUS_CODE: -' "$out/results.txt"; then exit 1; fi
# Keep Android's first-run notification prompt from covering the activity under test.
adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
adb shell am start -W -n "$app/com.companion.cc.MainActivity" | grep -F 'Status: ok'
adb shell uiautomator dump /sdcard/launch.xml
adb exec-out screencap -p > "$out/launch.png"
adb pull /sdcard/launch.xml "$out/launch.xml"
grep -Fq "package=\"$app\"" "$out/launch.xml"
