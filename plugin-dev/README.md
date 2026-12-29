# Plugin development tools

Build with JDK 25 or later. Standalone plugin hosts require Java 25 or later and
Tomcat 11. Deploy plugins built against the matching server modules.

## Adding a new plugin

1. Run the plugin generator from the `plugin-dev` directory:
   - Linux / macOS: `./create-plugin-simple.sh` (requires `perl`)
   - Windows: `create-plugin-simple.bat`
2. Answer the questions: plugin identifier, description, name, icon, whether the plugin has an action
   for a device and a settings page, whether a separate settings permission is required, and the port
   for development.
3. The script creates the plugin in `plugins/<id>` from the template `templates/simple`
   and adds it to `plugins/pom.xml` and `server/pom.xml` (before the `@@PLUGIN-GENERATOR` markers).
4. Build the project:
   ```
   cd ..
   mvn install
   ```
5. Implement the plugin:
   - back-end: `plugins/<id>/src/main/java/com/hmdm/plugins/<id>/rest/<Id>Resource.java`,
     database changes in `plugins/<id>/src/main/resources/liquibase/<id>.changelog.xml`;
   - front-end: `plugins/<id>/src/main/web/projects/<id>/src/app/pages`,
     texts in `plugins/<id>/src/main/web/projects/<id>/public/i18n`.

Follow the [frontend setup and port list](../BUILD.md#frontend-development).
Keep the pnpm link to the shell's built `dist/hmdm-ui-kit`. The remote name
must match the plugin ID. Expose `./routes` from `src/app/app.routes.ts` and
export `MFE_ROUTES` there. Keep `tsconfig.federation.json` beside the
[federation configuration](templates/simple/src/main/web/projects/__PLUGIN_ID__/federation.config.mjs).
For embedded plugins, Maven packages `dist/<id>/browser` under
`META-INF/resources/plugins/<id>` in the plugin JAR inside `WEB-INF/lib`.

## Making a license

The license is checked by the plugin itself: the `/license` REST method of the plugin verifies the license
signature with the public key. Licenses are signed by the license generator `keygen` with the private key.

1. Open `keygen/index.html` in a browser.
2. On the first run, the keys are not set: click **Generate key pair** and follow the instructions
   in the dialog:
   - paste the private and public keys into `keygen/js/main.js`;
   - paste the public key into `PUBLIC_KEY` in the plugin's `rest/<Id>Resource.java`,
     and uncomment `PUBLIC_KEY`, the `LicenseDAO` field and constructor parameter, and the license check code in the `license()` method
     (the required imports are listed in the comment).

   Keep the private key secret: do not commit it. If it is lost, no new licenses can be issued
   for the same public key.
3. Rebuild the project (`mvn install`).
4. Generate a license in `keygen/index.html`:
   - **Plugins**: the plugin identifiers in quotes, separated by commas, e.g. `"demo"`;
   - **Expiration date**: `YYYY-MM-DD`, empty for a license without expiration;
   - **Domain**: empty for all domains;
   - **Number of devices**, **Purchase link** (can be empty).
5. Add the license in the web panel: user menu → **Licenses** → add the license key.

## Source code repository structure

To store the plugin source code, the following approaches could be used:

1. Use a fork of Headwind MDM

- Fork the Headwind MDM repository
- Create a plugin
- Commit changes to your fork

Pro: It's a simplest workflow.
Con: If your plugin is open source, it's difficult to connect it to another user's Headwind MDM build.

Recommendation: use this approach for private and commercially distributed plugins.

2. Create a submodule

- Fork the Headwind MDM repository
- Create a plugin
- Create a submodule for your plugin
- Commit changes to the submodule

Pro: Easy to re-use in another user's Headwind MDM build.
Con: Repository with submodules is a more complicated structure than a plain repository.

Recommendation: use this approach for free and open source plugins.

## Plugin packaging options

The plugin packaging option is managed by the `<packaging>` tag in the plugin's `pom.xml` file.

- JAR (default)
The plugin is included in the Headwind MDM WAR file. This option (used by default) is recommended for development purposes. 

- WAR
The plugin is built as a standalone WAR with its context descriptor embedded.

## Building as WAR

The simple plugin template provides the `war` profile. The six built-in plugin
POMs declare JAR packaging. Running `-P war` on those POMs alone will not build
a standalone ZIP. Use matching standalone artifacts from your plugin distributor.

To build a plugin generated from the simple template as a WAR:
- Remove the plugin dependency from `server/pom.xml`.
- run the command

    mvn install -P war
	
The ZIP in `target` contains `webapps/plugins#<id>.war`. The build embeds
`conf/context.xml` as `META-INF/context.xml` in the WAR. For a non-ROOT core,
set `core.context.path` in `conf/context.xml` before building (see below).

## Deploying the plugin

**Applicable to Headwind MDM web console 7.05 and above**

Deploy the core and plugin on the same Tomcat Host. Keep the core's external
context descriptor in the Host's `configBase` (for example,
`conf/Catalina/localhost/mdm.xml`). With startup auto-deployment and embedded
descriptors enabled (`deployOnStartup="true"`, `deployXML="true"`), Tomcat
deploys that descriptor before the standalone WARs in `webapps`. Keep Host
`copyXML` disabled so the plugin stays in the WAR deployment phase.

To migrate an existing standalone deployment, copy any required settings from
its external descriptor into the plugin's source descriptor and rebuild.
Keep credentials out of distributed WARs. With Tomcat stopped, back up the old
descriptor outside `configBase`, remove it from `configBase`, and deploy the
rebuilt WAR. Do not remove the core descriptor. Restart Tomcat and check that
the core finishes deployment before the plugin starts. Hosts that require
external plugin descriptors still need core-first deployment and may need to
redeploy plugins after a restart.
For a plugin delivered as a standalone WAR, omit its corresponding JAR from the
core build so its background jobs do not run twice.

The plugin should be available within a few seconds once Tomcat deploys the plugin web application. Reload the 
Headwind MDM web application to make the plugin available in **Functions** and **Settings** menus.

### MQTT delivery from standalone plugins

Deploy the plugin and core on the same trusted Tomcat host. The plugin context
needs `crossContext="true"` to access core configuration and its MQTT publisher.
The default core path is `/`. For a core deployed at `/mdm`, use this in the
plugin's context XML, preserving any other parameters.

```xml
<Context crossContext="true" copyXML="false">
    <Parameter name="core.context.path" value="/mdm"/>
</Context>
```

Push, Messaging, Device Info and Device Log use the core publisher. Custom plugins
using these notification bindings should pass their own servlet context to
`new NotificationEngineSelectorModule(context)`. Keep the MQTT broker and publisher
lifecycle in the core WAR. Only deploy trusted applications with cross-context access.

To verify deployment, send a harmless test message to one MQTT-connected test device
and check delivery before and after redeploying the core WAR. If the plugin reports
`Core MQTT publisher unavailable`, check the configured path, cross-context access
and core startup logs. Standalone plugins persist polling messages in PostgreSQL. Only the core WAR
owns active long polls, so delivery can wait until the device's next poll.

## Troubleshooting

Older versions of Headwind MDM may require adjustment of the `/var/lib/tomcat11/conf/Catalina/localhost/ROOT.xml` file.

1. Switch sessions to database (cross-application) storage

Find the `session.class` parameter in `ROOT.xml`. If it is not found or doesn't have the `Db` attribute, add this parameter:

    <Parameter name="session.class" value="Db"/>

This switches the session mechanism from Tomcat-native (which is not shareable between WAR files) to the database storage.

2. Make the root config cross-context

If the second line of your `ROOT.xml` file is

    <Context>

change it to

    <Context crossContext="true">

This makes the config available in all web applications so plugins can use it.


