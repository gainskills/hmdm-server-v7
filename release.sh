#!/bin/bash
# Build the WAR and shared libraries together, then publish one checked archive.
set -eu
cd "$(dirname "$0")"
command -v python3 >/dev/null

source build/select-java.sh
select_build_java

mvn clean install '-Pfrontend,!more-plugins' -Dsurefire.timeout=120
python3 -I install/check-war.py server/target/launcher.war
bash install/check-shared-libs.sh target/shared-libs target/shared-libs
"$JAVA_HOME/bin/java" -cp 'target/shared-libs/*' tests/SharedLibraries.java

python3 -I - <<'PY'
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree import ElementTree
from zipfile import ZipFile, ZIP_DEFLATED

with ZipFile('server/target/launcher.war') as war:
    entries = set(war.namelist())
    for name in ('rest/resource/TwoFactorResource', 'service/TwoFactorService'):
        if f'WEB-INF/classes/com/hmdm/{name}.class' not in entries:
            raise SystemExit('Built-in MFA is missing from the release WAR')
    if any(name.startswith('WEB-INF/lib/xtra-') and name.endswith('.jar') for name in entries):
        raise SystemExit('More plugins must not be bundled in the release WAR')

version = ElementTree.parse('server/pom.xml').findtext('{*}version')
if not version or not version[0].isdigit() or '/' in version:
    raise SystemExit('Expected a literal server version')
output = Path(f'target/hmdm-{version}.zip')
checksum_output = Path(f'{output}.sha256')
files = {
    f'hmdm-{version}-os.war': Path('server/target/launcher.war'),
    'README.md': Path('install/README.md'),
}
for name in '''LICENSE NOTICE hmdm_install.sh migrate.sh tomcat11.service update-web-app.sh
               cpu_monitor.sh iptables-tomcat.sh letsencrypt-ssl.sh logrotate.sh
               install/check-mqtt-uri.py install/check-war.py install/check-shared-libs.sh install/check-tomcat.sh
               install/install-updater.sh install/migrate-context.py install/render-sql.sh
               install/mosquitto/README.md install/mosquitto/config/acl install/mosquitto/config/mosquitto.conf
               install/context_template.xml install/logback_template.xml'''.split():
    files[name] = Path(name)
for lang in ('en', 'ru'):
    sql = f'install/sql/hmdm_init.{lang}.sql'
    files[sql] = Path(sql)
    for purpose in ('recovery', 'signup', 'signup_complete'):
        for part in ('subj', 'body'):
            email = f'install/emails/{lang}/{purpose}_{part}.txt'
            files[email] = Path(email)
for jar in sorted(Path('target/shared-libs').glob('*.jar')):
    files['lib/' + jar.name] = jar

with TemporaryDirectory(dir='target') as stage:
    archive = Path(stage) / output.name
    with ZipFile(archive, 'w', ZIP_DEFLATED) as release:
        for name, source in files.items():
            if source.is_symlink() or not source.is_file():
                raise SystemExit(f'Missing or unsafe release file: {source}')
            release.write(source, 'hmdm-install/' + name)
    with ZipFile(archive) as release:
        if release.testzip():
            raise SystemExit('Release ZIP failed integrity check')
    digest = sha256()
    with archive.open('rb') as data:
        for chunk in iter(lambda: data.read(1 << 20), b''):
            digest.update(chunk)
    checksum_line = f'{digest.hexdigest()}  {output.name}\n'
    checksum = Path(stage) / checksum_output.name
    checksum.write_text(checksum_line, encoding='ascii')
    archive.replace(output)
    checksum.replace(checksum_output)
print(output)
print(checksum_output)
print(checksum_line, end='')
PY
