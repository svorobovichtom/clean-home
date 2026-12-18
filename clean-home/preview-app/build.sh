#!/bin/zsh
# Собирает preview-app/build/launcher-preview.apk из prototype/ без Gradle: aapt2 + javac + d8 + apksigner.
#   ./preview-app/build.sh
# Install:    adb -s <tv ip>:5555 install -r preview-app/build/launcher-preview.apk
# Remove:     adb -s <tv ip>:5555 uninstall tv.launcher.preview
set -euo pipefail
cd "${0:A:h}"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
SDK=~/Library/Android/sdk; BT=$SDK/build-tools/34.0.0; JAR=$SDK/platforms/android-34/android.jar
B=build; rm -rf $B; mkdir -p $B/assets/wallpapers $B/assets/logos $B/assets/fonts $B/classes $B/dex $B/res/drawable

# 1. Страница: прототип как есть + шрифт с диска, viewport под WebView, подсказка про пульт
P=../prototype
cp $P/audit.js $B/assets/
cp $P/logos/* $B/assets/logos/
for w in graphite ember; do cp $P/wallpapers/$w.jpg $B/assets/wallpapers/; done
# Real artwork, if prototype/tools/fetch_posters.py was run (it stays out of git; the TMDB key is not in it)
[[ -d $P/posters ]] && cp -R $P/posters $B/assets/
cp fonts/*.woff2 fonts/inter.css $B/assets/fonts/
python3 -I - "$P/index.html" "$B/assets/index.html" <<'EOF'
import sys,re
s=open(sys.argv[1],encoding='utf-8').read()
s=re.sub(r'<link rel="preconnect"[^>]*>\s*','',s)
s,n=re.subn(r'<link href="https://fonts.googleapis.com[^>]*>','<link href="fonts/inter.css" rel="stylesheet">\n<meta name="viewport" content="width=1920,user-scalable=no">',s)
assert n==1,'font link'
s,n=re.subn(r'(<div id="hint") data-t="hint">[^<]*(</div>)',r'\1>Red theme · Green wallpaper · Yellow music · Blue PS5 turns on · Home exit\2',s)
assert n==1,'hint'
open(sys.argv[2],'w',encoding='utf-8').write(s)
EOF

# 2. Баннер 320×180 для списка приложений
python3 - $B/res/drawable/banner.png <<'EOF'
import sys
from PIL import Image,ImageDraw,ImageFont
W,H=320,180; im=Image.new('RGB',(W,H),'#0b0b10'); d=ImageDraw.Draw(im)
for y in range(H):
    for x in range(0,W,4):
        t=max(0,1-((x-230)**2/160**2+(y-150)**2/120**2)); c=(int(11+60*t),int(11+40*t),int(16+70*t)); d.rectangle([x,y,x+3,y],fill=c)
f=lambda n:ImageFont.truetype('/System/Library/Fonts/Helvetica.ttc',n)
d.text((24,56),'23:10',font=f(44),fill='#ffffff')
d.text((26,112),'Лаунчер · прототип',font=f(20),fill=(255,255,255,170))
im.save(sys.argv[1])
EOF

# 3. Ресурсы, код, dex, подпись
$BT/aapt2 compile --dir $B/res -o $B/res.zip
$BT/aapt2 link -o $B/base.apk -I $JAR --manifest AndroidManifest.xml -A $B/assets \
  --min-sdk-version 26 --target-sdk-version 30 --version-code 1 --version-name 0.1 $B/res.zip
javac -nowarn -source 8 -target 8 -cp $JAR -d $B/classes src/tv/launcher/preview/Main.java 2>&1 | grep -v "bootstrap classpath\|^1 warning\|source value 8\|target value 8\|To suppress warnings" || true
$BT/d8 --min-api 26 --lib $JAR --output $B/dex $B/classes/tv/launcher/preview/*.class
(cd $B/dex && zip -q ../base.apk classes.dex)
$BT/zipalign -f 4 $B/base.apk $B/aligned.apk
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out $B/launcher-preview.apk $B/aligned.apk
rm -f $B/base.apk $B/aligned.apk $B/res.zip; rm -rf $B/classes $B/dex
ls -la $B/launcher-preview.apk
