#!/bin/bash
# Cold and warm start of Still Music on the phone (adb only), N runs each; reads the StillPerf marks (Perf.kt).
A="adb -s 58061FDCQ0055C"; N=${1:-5}; P=app.still.music
for i in $(seq $N); do
  $A shell am force-stop $P; sleep 2; $A logcat -c
  tt=$($A shell am start -W -n $P/.MainActivity | grep TotalTime | awk '{print $2}')
  sleep 5
  lg=$($A logcat -d -s StillPerf:I ActivityTaskManager:I | grep -E "StillPerf|Fully drawn $P")
  fd=$(echo "$lg" | grep -o "Fully drawn $P/.MainActivity: +[0-9s]*ms" | grep -o "+.*")
  ll=$(echo "$lg" | grep -oE "library.(load|warm) [0-9]*ms" | tr "\n" " "); ac=$(echo "$lg" | grep -oE "(app.onCreate|service.restore) [0-9]*ms" | tr "\n" " "); ff=$(echo "$lg" | grep -o "first-library-frame [0-9]*ms")
  echo "cold $i: firstFrame ${tt}ms | fullyDrawn $fd | $ff | $ll | $ac"
done
for i in $(seq $N); do
  $A shell input keyevent KEYCODE_HOME >/dev/null; sleep 2
  tt=$($A shell am start -W -n $P/.MainActivity | grep -E "TotalTime|LaunchState" | tr '\n' ' ')
  echo "warm $i: $tt"; sleep 2
done
