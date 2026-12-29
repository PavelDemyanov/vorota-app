#!/usr/bin/env bash
# Личная сборка SM Dash: публичная версия + строка «Показывать кнопки приложения „Ворота“» в блоке SM DASH.
# Публичный репозиторий и публичные сборки не трогает: всё собирается в копиях.
#
#   build.sh            → build/SMDash-<версия>-vorota.apk (тем же ключом, ставится поверх публичной)
#
# Берёт текущее дерево настроек (по Patcher.SETTINGS_PATCHED_MD5 проверяет, что оно то самое, из которого
# собрана публичная панель) и текущую рабочую копию screenmate-dash. Запускать ПОСЛЕ публичной сборки.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
CS=/Volumes/smdash_cs
DASH="$HOME/Projects/screenmate-dash"
TREE="${1:-settings113}"                      # новая версия настроек — передать новое дерево
OUT="$HERE/build"; WORK="$CS/personal"
[ -d "$CS/$TREE" ] || { echo "нет $CS/$TREE — hdiutil attach ~/projects/screenmate/smdash_cs.sparseimage"; exit 1; }
PATCHER="app/src/main/java/app/smdash/Patcher.kt"
WANT=$(sed -n 's/.*const val SETTINGS_PATCHED_MD5 = "\([0-9a-f]*\)".*/\1/p' "$DASH/$PATCHER")
HAVE=$(md5 -q "$CS/patched_$TREE.apk")
[ "$WANT" = "$HAVE" ] || { echo "!! $TREE — не то дерево, из которого собрана панель в screenmate-dash ($HAVE, нужен $WANT)"; exit 1; }

# личная = публичная + строка: сначала окончательная публичная сборка, и ровно из тех же исходников
PUBLIC="$DASH/app/build/outputs/apk/debug/app-debug.apk"
[ -f "$PUBLIC" ] || { echo "!! нет публичной сборки $PUBLIC — сначала собрать её"; exit 1; }
NEWER=$(find "$DASH/app/src" "$DASH/app/build.gradle.kts" "$HOME/Projects/screenmate/inject/SmdashPanel.java" -type f -newer "$PUBLIC" | head -3)
[ -z "$NEWER" ] || { echo "!! исходники новее публичной сборки — пересобрать её:"; echo "$NEWER"; exit 1; }

rm -rf "$WORK"; mkdir -p "$WORK" "$OUT"
echo "==> настройки Screenmate: вызов VorotaRow после SmdashPanel"
rsync -a --exclude build "$CS/$TREE/" "$WORK/settings/"
python3 -I - "$WORK/settings" <<'PY'
import pathlib, sys
call = "    invoke-static {p0}, Lapp/smdash/inject/SmdashPanel;->inject(Landroid/view/View;)V\n"
hits = [f for f in pathlib.Path(sys.argv[1], "smali").rglob("*.smali") if call in f.read_text()]
assert len(hits) == 1, hits
s = hits[0].read_text(); assert s.count(call) == 1
hits[0].write_text(s.replace(call, call + "\n" + call.replace("SmdashPanel", "VorotaRow")))
print("   ", hits[0].name)
PY
sed -e "s|^DEC=.*|DEC=\"$WORK/settings\"|" -e "s|^OUT=.*|OUT=\"$WORK/patched_settings.apk\"|" \
    -e "s|\"\$HERE/SmdashPanel.java\"|\"\$HERE/SmdashPanel.java\" \"$HERE/VorotaRow.java\"|" "$CS/build_$TREE.sh" > "$WORK/build_settings.sh"
grep -q 'VorotaRow.java' "$WORK/build_settings.sh" || { echo "!! build_$TREE.sh изменился — VorotaRow не подставлен"; exit 1; }
bash "$WORK/build_settings.sh" > "$WORK/log" 2>&1 || { cat "$WORK/log"; exit 1; }
# javac в build_settings*.sh ошибку не поднимает, а без класса раздел «Экран» упал бы уже в машине
unzip -p "$WORK/patched_settings.apk" classes2.dex | grep -qa 'Lapp/smdash/inject/VorotaRow;' || { cat "$WORK/log"; echo "!! VorotaRow не скомпилирован"; exit 1; }
MD5=$(md5 -q "$WORK/patched_settings.apk")

echo "==> SM Dash"
rsync -a --exclude build --exclude .gradle --exclude .git --exclude .kotlin "$DASH/" "$WORK/dash/"
cp "$WORK/patched_settings.apk" "$WORK/dash/app/src/main/assets/patched_settings.apk"
sed -i '' "s/$WANT/$MD5/" "$WORK/dash/$PATCHER"
grep -q "SETTINGS_PATCHED_MD5 = \"$MD5\"" "$WORK/dash/$PATCHER"
VER=$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' "$DASH/app/build.gradle.kts")
# суффикс виден в шапке блока SM DASH; на сравнение версий при обновлении он не влияет
sed -i '' "s/versionName = \"$VER\"/versionName = \"$VER-vorota\"/" "$WORK/dash/app/build.gradle.kts"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
(cd "$WORK/dash" && "$HOME/tools/gradle-8.9/bin/gradle" clean assembleDebug --no-daemon -q 2>&1 | { grep -v "^w: \|warning:" || true; })
cp "$WORK/dash/app/build/outputs/apk/debug/app-debug.apk" "$OUT/SMDash-$VER-vorota.apk"
[ "$(unzip -p "$OUT/SMDash-$VER-vorota.apk" assets/patched_settings.apk | md5)" = "$MD5" ]
# чем личная отличается от публичной: только манифест (версия), панель и dex с её md5
python3 -I - "$PUBLIC" "$OUT/SMDash-$VER-vorota.apk" <<'PY'
import re, sys, zipfile
a, b = ({i.filename: i.CRC for i in zipfile.ZipFile(p).infolist() if not i.filename.startswith("META-INF/")} for p in sys.argv[1:])
diff = sorted(n for n in a.keys() | b.keys() if a.get(n) != b.get(n))
extra = [n for n in diff if n not in ("AndroidManifest.xml", "assets/patched_settings.apk") and not re.fullmatch(r"classes\d*\.dex", n)]
print("    отличия от публичной:", ", ".join(diff))
if extra: sys.exit(f"!! лишние отличия: {extra}")
PY
rm -rf "$WORK"
echo "OK: $OUT/SMDash-$VER-vorota.apk (панель $MD5)"
