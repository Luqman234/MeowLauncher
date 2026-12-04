#!/usr/bin/env bash
set -euo pipefail

serial="${1:?Pass the serial of a disposable Android emulator, such as emulator-5554}"
case "$serial" in
  emulator-[0-9]*) ;;
  *) printf 'Expected an emulator serial.\n' >&2; exit 2 ;;
esac

sdk="${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
java_dir="${JAVA_HOME:?Set JAVA_HOME to a JDK 17 directory}"
adb=("$sdk/platform-tools/adb" -s "$serial")
tools="$sdk/build-tools/36.0.0"
cd "$(dirname "$0")/.."
app="app/build/outputs/apk/debug/app-debug.apk"
tests="app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
temp="$(mktemp -d)"
cleanup() {
    "${adb[@]}" shell rm -f /data/local/tmp/hyprlauncher-probe.apk >/dev/null 2>&1 || true
    rm -rf -- "$temp"
}
trap cleanup EXIT

cat > "$temp/AndroidManifest.xml" <<'MANIFEST'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.hyprlauncher.probe">
    <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36" />
    <application android:hasCode="false" android:label="Hyprlauncher Probe">
        <activity android:name="android.app.Activity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
MANIFEST

"$tools/aapt2" link -I "$sdk/platforms/android-36/android.jar" --manifest "$temp/AndroidManifest.xml" -o "$temp/unsigned.apk"
"$java_dir/bin/keytool" -genkeypair -keystore "$temp/probe.p12" -storepass probe-test -alias probe \
    -keyalg RSA -keysize 2048 -validity 7 -dname 'CN=Hyprlauncher test fixture' >/dev/null 2>&1
JAVA_HOME="$java_dir" "$tools/apksigner" sign --ks "$temp/probe.p12" --ks-pass pass:probe-test \
    --out "$temp/signed.apk" "$temp/unsigned.apk"

"${adb[@]}" install --no-streaming -r "$app"
"${adb[@]}" install --no-streaming -r "$tests"
"${adb[@]}" push "$temp/signed.apk" /data/local/tmp/hyprlauncher-probe.apk
"${adb[@]}" shell am instrument -w -r -e packageFixture enabled \
    dev.hyprlauncher.test/androidx.test.runner.AndroidJUnitRunner | tee "$temp/result"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$temp/result"
! grep -Eq '^INSTRUMENTATION_STATUS_CODE: -[34]$' "$temp/result"
