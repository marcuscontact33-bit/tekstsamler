#!/bin/bash
# Kører Tekstsamler i emulatoren mod rigtige websites med appens standardindstillinger og gemmer log, hukommelse og evt. fejl.
set -x
mkdir -p test-resultat
adb install -r Tekstsamler.apk
adb shell pm grant dk.tekstsamler android.permission.POST_NOTIFICATIONS || true
adb logcat -c
adb shell am start -n dk.tekstsamler/.MainActivity --es autostart "https://books.toscrape.com/,https://quotes.toscrape.com/,https://www.dr.dk/,https://www.ottoentreprise.dk/" --ei automax 20000
for i in $(seq 1 36); do
  sleep 10
  echo "--- $((i*10)) s" >> test-resultat/hukommelse.txt
  adb shell dumpsys meminfo dk.tekstsamler | grep -E "TOTAL PSS|TOTAL RSS|Java Heap|Native Heap" >> test-resultat/hukommelse.txt 2>&1
  if ! adb shell pidof dk.tekstsamler > /dev/null; then echo "PROCES VÆK efter $((i*10)) s" >> test-resultat/status.txt; break; fi
  adb shell ls /sdcard/Download/Tekstsamler/ 2>/dev/null | grep -q autotest && ! adb shell dumpsys activity services dk.tekstsamler | grep -q CrawlService && break
done
echo "Slut efter ca. $((i*10)) s" >> test-resultat/status.txt
adb logcat -d > test-resultat/logcat_alt.txt
grep -E "Tekstsamler|tekstsamler|AndroidRuntime|FATAL|lowmemorykiller|ANR in" test-resultat/logcat_alt.txt | tail -400 > test-resultat/logcat.txt || true
grep -B2 -A60 "FATAL EXCEPTION" test-resultat/logcat_alt.txt > test-resultat/fejl.txt || echo "Ingen FATAL EXCEPTION i loggen" > test-resultat/fejl.txt
grep -iE "kill.*tekstsamler|tekstsamler.*(died|kill)|lowmemorykiller" test-resultat/logcat_alt.txt > test-resultat/lukket.txt || true
adb shell ls -la /sdcard/Download/Tekstsamler/ > test-resultat/filer.txt 2>&1 || true
f=$(adb shell ls /sdcard/Download/Tekstsamler/ 2>/dev/null | grep autotest | head -1 | tr -d '\r')
[ -n "$f" ] && adb pull "/sdcard/Download/Tekstsamler/$f" test-resultat/autotest.zip || true
adb exec-out screencap -p > test-resultat/skaerm_slut.png || true
# Åbn appen igen for at se om den viser en fejlrapport
adb shell am force-stop dk.tekstsamler
adb shell am start -n dk.tekstsamler/.MainActivity
sleep 5
adb exec-out screencap -p > test-resultat/skaerm_genstart.png || true
ls -la test-resultat
exit 0
