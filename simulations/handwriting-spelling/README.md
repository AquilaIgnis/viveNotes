# Handwriting spelling on tightly spaced lines

The Work notebook's "spelling" page has a widely spaced first paragraph that was checked correctly
and a tightly spaced second one, with a line pitch of about 32 page units, where no misspelling was
marked. This directory has the tool that showed why: a dump of one real page, run on a device, and a
script that prints it.

## Tools

- `SpellingPageDiagnosticTest.kt` is an instrumented test. It copies `notes.db` with its `-wal` and
  `-shm` into the cache and reads the page from that copy, so it never writes to the notebook. For
  every line it records the raster and each reading the recognizer returned: text, confidence, CTC
  character edges and character scores. It also records the line's strokes, then runs the whole
  spelling pipeline and stores the words kept, the ones flagged and the underlines the editor would
  draw. Everything goes to `files/spelling-diag/` in the app's private storage.
- `summarize.py` prints that dump. For each line it shows the gap-separated stroke groups and every
  reading, with each word's mean character score, optical x range and per-character scores. Then it
  lists the words kept and the marks shown. With a page y coordinate as its second argument, it
  squeezes the ink below that y vertically and counts lines with a Python copy of the app's temporal
  line splitter.

## Running

```bash
cp simulations/handwriting-spelling/SpellingPageDiagnosticTest.kt app/src/androidTest/java/com/vivenotes/ai/
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.vivenotes.ai.SpellingPageDiagnosticTest \
  -e pageId 01a22a33-4c62-7e2f-9295-7d44ac1599d7 com.vivenotes.debug.test/com.vivenotes.ViveNotesTestRunner
adb exec-out run-as com.vivenotes.debug tar -cf - -C files spelling-diag > diag.tar
tar -xf diag.tar
python3 simulations/handwriting-spelling/summarize.py spelling-diag/groups.json 700
adb shell run-as com.vivenotes.debug rm -rf files/spelling-diag
```

The page id is the emulator's Work › spelling page. `am instrument` restarts the app process, so the
app on screen closes. App data and the model stay, unlike with `connectedAndroidTest`. Delete
`files/spelling-diag` afterwards, because it holds rasters of the handwriting. Remove the test from
`androidTest` again when you are done.

## Findings

Line segmentation was not the cause. The second paragraph splits into its five lines, and
`results/work-spelling-page.txt` shows the page staying at ten lines down to 65% of that
paragraph's line spacing. At 60% two of its lines merge. The marks were lost after recognition:

- A flagged word was hidden whenever any other stroke overlapped its box. In tight lines the next
  line's ascenders always do, which hid "perpetualy" and also "sugestions" in the first paragraph.
- A whole line was dropped whenever its token count differed from its count of stroke groups. A comma
  written apart from its word, a comma read without a space ("things,until") or a word written with
  a gap ("dea th.") each did that. This lost "mesure" and "consumation".
- The recognizer read "althar" as "al thar," inside one stroke group.

After the fix the page flags Polinomial, speling, polinomial, sircle, does't, bacground,
sugestions, perpetualy, althar, mesure and consumation. It does not flag blve (blue), dea/th, veon
(upon), ontil (until) or cil (evil). "sacrifised" is still not flagged, because it reads at a mean
character score of 0.78. The device readings of the page's 17 recognized lines are the fixture
`app/src/test/resources/spelling/tight-paragraph.json`, which `TightParagraphWordsTest` replays on
the JVM.
