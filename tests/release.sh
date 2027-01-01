#!/bin/bash
# Exercise release assembly without a real Maven/Node build or host changes.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export RELEASE_SOURCE="$root" RELEASE_FIXTURE="$tmp"
python3 - <<'PYTHON'
import os
from pathlib import Path
from shutil import copy2

root, target = map(Path, (os.environ['RELEASE_SOURCE'], os.environ['RELEASE_FIXTURE']))
sources = list(root.glob('*.sh')) + list((root / 'install').rglob('*'))
sources += [root / p for p in ('LICENSE', 'NOTICE', 'tomcat11.service', 'build/select-java.sh', 'server/pom.xml', 'tests/SharedLibraries.java')]
for source in sources:
    if source.is_file():
        destination = target / source.relative_to(root)
        destination.parent.mkdir(parents=True, exist_ok=True)
        copy2(source, destination)
for path in ('server/build.properties', 'server/target/context.xml', 'twofactor.key'):
    destination = target / path
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text('private-key-fixture-never-package')
PYTHON
cd "$tmp"
mkdir -p tools jdk/bin
cat > jdk/bin/java <<'STUB'
#!/bin/bash
case "$*" in
    '-version') echo 'openjdk version "25.0.1"' >&2 ;;
    '-XshowSettings:properties -version') echo "    java.home = $JAVA_HOME" >&2 ;;
    "-cp target/shared-libs/* tests/SharedLibraries.java") ;;
    *) exit 1 ;;
esac
STUB
cp jdk/bin/java jdk/bin/javac
cat > tools/mvn <<'STUB'
#!/bin/bash
printf '%s\n' "$@" > build-arguments
python3 - <<'PYTHON'
import os
from pathlib import Path
from zipfile import ZipFile

Path('server/target').mkdir(parents=True, exist_ok=True)
Path('target/shared-libs').mkdir(parents=True, exist_ok=True)
Path('target/shared-libs/example-1.jar').write_bytes(b'fixture')
with ZipFile('server/target/launcher.war', 'w') as war:
    war.writestr('WEB-INF/web.xml', '<web-app><listener><listener-class>com.hmdm.guice.Initializer</listener-class></listener></web-app>')
    war.writestr('WEB-INF/classes/com/hmdm/guice/Initializer.class', b'fixture')
    if os.environ.get('MODE') != 'missing-mfa':
        for name in ('rest/resource/TwoFactorResource', 'service/TwoFactorService'):
            war.writestr('WEB-INF/classes/com/hmdm/' + name + '.class', b'fixture')
    if os.environ.get('MODE') == 'xtra':
        war.writestr('WEB-INF/lib/xtra-0.1.0.jar', b'fixture')
PYTHON
STUB
chmod +x jdk/bin/* tools/mvn
export JAVA_HOME="$tmp/jdk" PATH="$tmp/tools:$tmp/jdk/bin:$PATH"

for MODE in missing-mfa xtra; do
    export MODE
    if /bin/bash release.sh > output 2>&1; then
        echo "Release accepted $MODE" >&2
        exit 1
    fi
    case "$MODE" in
        missing-mfa) grep -q 'Built-in MFA' output || { cat output; exit 1; } ;;
        xtra) grep -q 'More plugins' output || { cat output; exit 1; } ;;
    esac
    [[ -z $(find target -name 'hmdm-*.zip*') ]] || exit 1
done
MODE=normal /bin/bash release.sh
grep -Fxq -- '-Pfrontend,!more-plugins' build-arguments || { echo 'Release did not disable More plugins' >&2; exit 1; }
python3 - <<'PYTHON'
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile
import xml.etree.ElementTree as ET

version = ET.parse('server/pom.xml').findtext('{*}version')
archive = Path(f'target/hmdm-{version}.zip')
with ZipFile(archive) as release:
    names = set(release.namelist())
    for name in ('README.md', 'install/context_template.xml', 'install/migrate-context.py', 'update-web-app.sh', 'lib/example-1.jar', f'hmdm-{version}-os.war'):
        assert 'hmdm-install/' + name in names, name
    for lang in ('en', 'ru'):
        assert f'hmdm-install/install/sql/hmdm_init.{lang}.sql' in names
        assert sum(name.startswith(f'hmdm-install/install/emails/{lang}/') for name in names) == 6
    assert not any(name.endswith(('context.xml', 'build.properties', '.key')) for name in names)
    assert all(b'private-key-fixture-never-package' not in release.read(name) for name in names)
assert archive.with_suffix('.zip.sha256').read_text() == f'{sha256(archive.read_bytes()).hexdigest()}  {archive.name}\n'
print('Release exclusions, payload and checksum passed')
PYTHON
