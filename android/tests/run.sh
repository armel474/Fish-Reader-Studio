#!/bin/sh
set -eu
project_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
test_output=$(mktemp -d)
trap 'rm -rf "$test_output"' EXIT HUP INT TERM
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/ScanSession.java" \
  "$project_root/tests/ScanSessionTest.java" \
  "$project_root/app/src/main/java/app/fishreadv2/ContinuousReading.java" \
  "$project_root/app/src/main/java/app/fishreadv2/ReadingSession.java" \
  "$project_root/tests/ReadingSessionTest.java"
java -cp "$test_output" app.fishreadv2.ScanSessionTest


java -cp "$test_output" app.fishreadv2.ReadingSessionTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/SpeechText.java" \
  "$project_root/app/src/main/java/app/fishreadv2/SpeechQueue.java" \
  "$project_root/tests/SpeechTest.java"
java -cp "$test_output" app.fishreadv2.SpeechTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/BubbleSize.java" \
  "$project_root/tests/BubbleSizeTest.java"
java -cp "$test_output" app.fishreadv2.BubbleSizeTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/FrenchProsody.java" \
  "$project_root/tests/ProsodyTest.java"
java -cp "$test_output" app.fishreadv2.ProsodyTest
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" "$project_root/tests/StructureTest.java"
java -cp "$test_output" app.fishreadv2.StructureTest
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/SpokenText.java" \
  "$project_root/app/src/main/java/app/fishreadv2/ScrollHandoff.java" \
  "$project_root/tests/FollowTest.java"
java -cp "$test_output" app.fishreadv2.FollowTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/ReaderNavigation.java" \
  "$project_root/tests/ReaderNavigationTest.java"
java -cp "$test_output" app.fishreadv2.ReaderNavigationTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/SentenceMap.java" \
  "$project_root/tests/SentenceMapTest.java"
java -cp "$test_output" app.fishreadv2.SentenceMapTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/ContinuousReading.java" \
  "$project_root/tests/ContinuousReadingTest.java"
java -cp "$test_output" app.fishreadv2.ContinuousReadingTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/FrenchNumbers.java" \
  "$project_root/app/src/main/java/app/fishreadv2/FrenchPronunciation.java" \
  "$project_root/tests/PronunciationTest.java"
java -cp "$test_output" app.fishreadv2.PronunciationTest
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/ReadingGrid.java" \
  "$project_root/tests/Release112Test.java"
java -cp "$test_output" app.fishreadv2.Release112Test
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" "$project_root/tests/FrenchNumbersTest.java"
java -cp "$test_output" app.fishreadv2.FrenchNumbersTest
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/PageFollow.java" "$project_root/tests/PageFollowTest.java"
java -cp "$test_output" app.fishreadv2.PageFollowTest
java com.sun.tools.javac.Main -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/ScreenPolicy.java" "$project_root/tests/ScreenPolicyTest.java"
java -cp "$test_output" app.fishreadv2.ScreenPolicyTest
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" "$project_root/app/src/main/java/app/fishreadv2/Viewport.java" "$project_root/tests/ViewportTest.java"
java -cp "$test_output" app.fishreadv2.ViewportTest
java com.sun.tools.javac.Main -cp "$test_output" -d "$test_output" \
  "$project_root/app/src/main/java/app/fishreadv2/WordSelection.java" "$project_root/tests/WordSelectionTest.java"
java -cp "$test_output" app.fishreadv2.WordSelectionTest
