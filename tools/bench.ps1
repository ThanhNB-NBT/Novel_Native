# Đo khởi động + khung hình (baselineprofile/.../Bench.kt) trên máy ảo/máy thật đang cắm. ~10 phút.
# Kết quả: baselineprofile/build/outputs/connected_android_test_additional_output/**/*benchmarkData.json
# Dùng: .\tools\bench.ps1   (so trước/sau: chạy trên cùng máy, cùng trạng thái đăng nhập)
# không đặt ErrorActionPreference=Stop: gradlew ghi cảnh báo ra stderr, PowerShell 5.1 coi là lỗi
Set-Location (Split-Path $PSScriptRoot)
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :baselineprofile:connectedBenchmarkAndroidTest `
    "-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true" `
    "-Pandroid.testInstrumentationRunnerArguments.class=com.thanhnb.novelnative.baselineprofile.Bench" `
    "-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR"
if ($LASTEXITCODE) { throw "Đo thất bại — xem baselineprofile/build/outputs/androidTest-results" }
Get-ChildItem baselineprofile\build\outputs\connected_android_test_additional_output\benchmark -Recurse -Filter '*benchmarkData.json' |
    Sort-Object LastWriteTime | Select-Object -Last 1 | ForEach-Object { $_.FullName }
