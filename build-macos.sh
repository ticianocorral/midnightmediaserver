#!/usr/bin/env bash
# Midnight Media Server — monta o app nativo do macOS para a instalacao pelo
# codigo-fonte.
#
# O wrapper (media-server.c) vai dentro de um bundle "Midnight Media Server.app"
# com Info.plist, icone e assinatura ad hoc. Assim o macOS mostra nome e icone
# do app em Itens de Login / Itens em Segundo Plano e nas permissoes
# (Privacidade e Seguranca), em vez de um binario solto chamado "media-server".
# O executavel tambem se chama "Midnight Media Server": para item sem
# desenvolvedor identificado, os Ajustes mostram o nome do executavel.
#
# Uso: build-macos.sh            (imprime no fim o caminho do executavel)
# Compatível com bash 3.2 (nativo do macOS).
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
SRC="$DIR/media-server.c"
APP="$DIR/Midnight Media Server.app"
EXEC="Midnight Media Server"
BIN="$APP/Contents/MacOS/$EXEC"
BUNDLE_ID="com.mediaserver.app"

if [ ! -f "$SRC" ]; then
    echo "✗ $SRC não encontrado. Rode este script dentro da pasta do Midnight Media Server." >&2
    exit 1
fi

if ! command -v clang >/dev/null 2>&1; then
    echo "✗ clang não encontrado. Instale as Command Line Tools: xcode-select --install" >&2
    exit 1
fi

VERSAO="$(sed -n 's/^__version__ *= *["'\'']\([^"'\'']*\)["'\''].*/\1/p' "$DIR/mediaserver/__init__.py" | head -1)"
[ -n "$VERSAO" ] || VERSAO="0.0.0"

rm -rf "$APP/Contents/MacOS"   # tira executaveis de nome antigo
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
clang -O2 -o "$BIN" "$SRC"
chmod +x "$BIN"

# Icone gerado do mesmo desenho do app (falha aqui nao impede o resto).
PY="${PYTHON:-}"
[ -n "$PY" ] || PY="$(command -v python3 || true)"
if [ -n "$PY" ]; then
    TMP_ICONES="$(mktemp -d)"
    if "$PY" "$DIR/packaging/gerar_icones.py" "$TMP_ICONES" >/dev/null 2>&1 \
        && [ -f "$TMP_ICONES/app.icns" ]; then
        cp "$TMP_ICONES/app.icns" "$APP/Contents/Resources/app.icns"
    else
        echo "! Não consegui gerar o ícone (o app fica com o ícone genérico)" >&2
    fi
    rm -rf "$TMP_ICONES"
fi

cat > "$APP/Contents/Info.plist" <<PLIST_EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleName</key>
    <string>Midnight Media Server</string>
    <key>CFBundleDisplayName</key>
    <string>Midnight Media Server</string>
    <key>CFBundleIdentifier</key>
    <string>$BUNDLE_ID</string>
    <key>CFBundleExecutable</key>
    <string>$EXEC</string>
    <key>CFBundleIconFile</key>
    <string>app</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>$VERSAO</string>
    <key>CFBundleVersion</key>
    <string>$VERSAO</string>
    <key>LSUIElement</key>
    <true/>
    <key>LSMinimumSystemVersion</key>
    <string>10.13</string>
</dict>
</plist>
PLIST_EOF

# Assinatura ad hoc: sem ela o macOS nao associa o LaunchAgent ao app.
codesign --force --sign - --identifier "$BUNDLE_ID" "$APP" >/dev/null 2>&1 \
    || echo "! codesign falhou (o app funciona, mas pode aparecer sem nome)" >&2

# Registra no LaunchServices: os Ajustes acham o app (nome e icone) pelo bundle id.
LSR=/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister
[ -x "$LSR" ] && "$LSR" -f "$APP" >/dev/null 2>&1 || true

# O binario solto antigo nao e mais usado.
rm -f "$DIR/media-server"

echo "✓ App montado: $APP"
echo "$BIN"
