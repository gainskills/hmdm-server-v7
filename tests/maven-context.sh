#!/bin/bash
# Exercise actual context generation without touching the checkout's local secrets.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
source "$root/build/select-java.sh"
select_build_java
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/server/conf" "$tmp/server/src/main/web/environment-templates" "$tmp/build"
cp "$root/pom.xml" "$tmp/pom.xml"
cp "$root/server/pom.xml" "$tmp/server/pom.xml"
cp "$root/server/conf/context.xml" "$tmp/server/conf/context.xml"
cp "$root/server/src/main/web/environment-templates/environment.ts.template" "$tmp/server/src/main/web/environment-templates/"
if [[ -f "$root/build/RenderContext.java" ]]; then cp "$root/build/RenderContext.java" "$tmp/build/"; fi
export CONTEXT_FIXTURE="$tmp"
for mode in ampersand literal missing; do
    export CONTEXT_MODE="$mode"
    python3 - <<'PYTHON'
import os
from pathlib import Path
keys = {'ampersand': 'fixture&invalid', 'literal': 'fixture&amp;literal"<>\'\\${project.version}@token@\nline\ttab'}
key = keys.get(os.environ['CONTEXT_MODE'])
path = Path(os.environ['CONTEXT_FIXTURE']) / 'server/build.properties'
value = '' if key is None else 'twofactor.encryption.key=' + key.replace('\\', '\\\\').replace('\n', '\\n').replace('\t', '\\t') + '\n'
if key is not None:
    value += 'cors.allowed.origins=https://mdm.example.com,https://admin.example.com:8443\n'
path.write_text(value)
path.with_name('expected.key').write_text(key or '')
PYTHON
    if ! mvn -q -f "$tmp/server/pom.xml" initialize > "$tmp/build.log" 2>&1; then cat "$tmp/build.log"; exit 1; fi
    python3 - <<'PYTHON'
import os
from pathlib import Path
import xml.etree.ElementTree as ET
path = Path(os.environ['CONTEXT_FIXTURE']) / 'server/target/context.xml'
parameter = ET.parse(path).find("Parameter[@name='twofactor.encryption.key']")
assert parameter is not None, 'MFA key parameter is not active'
assert parameter.get('value') == path.parent.parent.joinpath('expected.key').read_text(), 'Maven changed the MFA key during XML rendering: ' + os.environ['CONTEXT_MODE']
cors = ET.parse(path).find("Parameter[@name='cors.allowed.origins']")
assert cors is not None, 'CORS parameter is not active'
expected = '${cors.allowed.origins}' if os.environ['CONTEXT_MODE'] == 'missing' else 'https://mdm.example.com,https://admin.example.com:8443'
assert cors.get('value') == expected, 'Maven changed CORS configuration'
PYTHON
done
printf 'jdbc.password=prefix&fixture-private-log-sentinel\n' > "$tmp/server/build.properties"
if mvn -f "$tmp/server/pom.xml" initialize > "$tmp/build.log" 2>&1; then
    echo 'Accepted invalid generated context XML' >&2
    exit 1
fi
if grep -q 'fixture-private-log-sentinel' "$tmp/build.log"; then
    echo 'XML parser exposed credential text in build diagnostics' >&2
    exit 1
fi
grep -q 'Invalid generated Tomcat context XML' "$tmp/build.log" || { cat "$tmp/build.log"; exit 1; }
echo 'Maven MFA key round-trip, CORS and missing-key checks passed'
