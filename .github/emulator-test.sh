#!/bin/bash
# Kører Tekstsamler i emulatoren mod rigtige websites og gemmer log + evt. fejl i test-resultat/
set -x
mkdir -p test-resultat
adb install -r Tekstsamler.apk
adb shell pm grant dk.tekstsamler android.permission.POST_NOTIFICATIONS || true
adb logcat -c
adb shell am start -n dk.tekstsamler/.MainActivity --es autostart "https://books.toscrape.com/,https://quotes.toscrape.com/,https://www.ottoentreprise.dk/" --ei automax 400
for i in $(seq 1 30); do
  sleep 10
  adb shell pidof dk.tekstsamler > /dev/null || echo "PROCES VÆK efter $((i*10)) s" >> test-resultat/status.txt
  adb shell ls /sdcard/Download/Tekstsamler/ 2>/dev/null | grep -q autotest && ! adb shell dumpsys activity services dk.tekstsamler | grep -q CrawlService && break
done
echo "Færdig efter ca. $((i*10)) s" >> test-resultat/status.txt
adb logcat -d > test-resultat/logcat_alt.txt
grep -E "Tekstsamler|AndroidRuntime|FATAL" test-resultat/logcat_alt.txt > test-resultat/logcat.txt || true
grep -B2 -A60 "FATAL EXCEPTION" test-resultat/logcat_alt.txt > test-resultat/fejl.txt || echo "Ingen FATAL EXCEPTION i loggen" > test-resultat/fejl.txt
adb shell run-as dk.tekstsamler cat files/fejlrapport.txt >> test-resultat/fejl.txt 2>&1 || true
adb shell ls -la /sdcard/Download/Tekstsamler/ > test-resultat/filer.txt 2>&1 || true
f=$(adb shell ls /sdcard/Download/Tekstsamler/ 2>/dev/null | grep autotest | head -1 | tr -d '\r')
[ -n "$f" ] && adb pull "/sdcard/Download/Tekstsamler/$f" test-resultat/autotest.zip || true
adb exec-out screencap -p > test-resultat/skaerm.png || true
ls -la test-resultat
exit 0
