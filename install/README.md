# Deploying Headwind MDM

Keep the versioned WAR and `lib/*.jar` together. Back up PostgreSQL, the Tomcat
configuration, application data and local templates before upgrading. Never use
the fresh installer to upgrade a database: it can drop existing tables.

## Ubuntu 24.04 or later

Use Java 25 or later, Tomcat 11, PostgreSQL and Python 3. Start the Tomcat
systemd service before running the installer. The installer checks Tomcat and
Java before offering to erase a database. If apt lacks `tomcat11`, install an
Apache Tomcat 11 release and configure its service first. Verify both versions
in Tomcat's startup log before upgrading an existing WAR.
Standalone plugin hosts have the same Java and Tomcat requirements. Create a database and its
owner first. From the extracted `hmdm-install` directory, run
`sudo bash ./hmdm_install.sh`. The installer renders the selected seed SQL and
executes it after schema creation. Leave `sql.init.script.path` unset here.
The installer copies `install/emails` to the installation directory. Edit those
copies for local branding. Keep `_LANGUAGE_` in all six `email.*` paths.

For upgrades, check `bash install/check-shared-libs.sh lib "$CATALINA_BASE/lib"`,
resolve conflicts and replace the matching libraries and WAR with Tomcat stopped.
Remove any old bundled `jakarta.mail-<version>.jar`; the release supplies
`jakarta.mail-api` and `angus-mail` instead.
Keep the existing context name and configuration. Review new templates against
your custom copies. `migrate.sh` is for Tomcat 9 migration. It installs the Java
25 package if `JAVA_HOME` is unset. If the package is unavailable, install Java
25 separately and pass its absolute path as `JAVA_HOME` when running migration.
If Tomcat terminates HTTPS, plan the cutover before running migration: the old
connector is saved in `server.xml.tomcat9.bak`, and the Tomcat 11 connector needs
its own PEM configuration. Replace legacy certificate-renewal and CPU monitor
scripts from the release, carrying over site settings. Verify HTTPS from a
client and test certificate renewal before retiring the old setup.
The installed WAR updater requires Python 3 and a running Tomcat 11 service on
Java 25 or later. It checks the configured service and Tomcat installation before
stopping the service. Use the full release when shared libraries need updating.

## Building a Docker image

Use a build stage with Python 3 and Bash to unpack the ZIP, run
`python3 -I install/check-war.py hmdm-*-os.war` and check the shared libraries.
Use a fresh Tomcat 11 / Java 25 image for each version. Copy `lib/*.jar` into
Tomcat's `lib/`, the WAR into `webapps/` under the chosen context name, and
`install/` into `/opt/hmdm/defaults/`. The Ubuntu installer and updater are
unnecessary for image replacement. The following startup steps only need Bash.

Supply a rendered Tomcat context in `conf/Catalina/localhost/` matching the WAR
name. Use `install/context_template.xml` as a reference, supplying real database,
URL, MQTT, storage and logging settings at deployment time. Keep credentials out
of the image. Persist uploads and database data separately from the image.

For `mqtt.server.uri`, `mqtt://` and `tcp://` both select plain TCP, while
`mqtts://` and `ssl://` both select TLS. An explicit scheme can also supply the
device endpoint when `mqtt.device.uri` is unset. A bare `host:port` is accepted
for the server connection and is not advertised to devices; set
`mqtt.device.uri` explicitly if the server connects using an internal Docker hostname.

Point the six `email.*` parameters to `/opt/hmdm/defaults/emails/_LANGUAGE_/`
with the filenames in the template. To override an individual file, bind mount
it read-only, for example `./welcome.txt:/opt/hmdm/defaults/emails/en/signup_body.txt:ro`.
Mounting a whole directory hides all defaults underneath it. Missing translations
fall back to English.

For a **new database only**, render the trusted seed before starting Tomcat.
Set `LOCATION` to the data directory, `ADMIN_EMAIL` to the initial administrator
address and `CLIENT_VERSION` and `CLIENT_APK` to the Android release and filename.
Export all four variables. Run as the Tomcat user with a private writable directory:

```bash
set -eu
umask 077
cd /opt/hmdm/defaults
case ${INSTALL_LANGUAGE:-en} in en|ru) ;; *) exit 1 ;; esac
bash render-sql.sh < "sql/hmdm_init.${INSTALL_LANGUAGE:-en}.sql" > /run/hmdm/init.sql
```

Set `sql.init.script.path` to `/run/hmdm/init.sql` for that first boot. To use a
custom seed, mount a trusted replacement over the selected `.sql` file read-only.
Keep substitution tokens inside single-quoted SQL literals. Start one replica and
verify that `settings` has rows and startup logs show no seed failure. The startup
task runs asynchronously when `settings` is empty. Remove the
parameter after provisioning. Leave it unset on upgrades; Liquibase handles schema
changes. Replace the image and retain only your overrides and persistent data.

On upgrades, Liquibase can log `Continuing past` for an index changeset whose
precondition says there is nothing to do: the index already exists, or there
is no invalid index to clean up. Check the final update result and any
`Unexpected index definitions` warning. The Guice 7 `sun.misc.Unsafe` warning
comes from the JVM and does not indicate a failed migration.
To print each Liquibase summary only once in Docker logs, add
`-Dliquibase.command.update.showSummaryOutput=CONSOLE` to `CATALINA_OPTS`.
Each module still reports its own update result.

Keep a single active replica when using scheduled push. Each replica runs its own
scheduler against the shared database, so multiple active replicas can send the
same scheduled command more than once.
