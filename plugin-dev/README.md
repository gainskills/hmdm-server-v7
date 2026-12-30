# Plugin development tools

## Adding a new plugin

1. Run the plugin generator from the `plugin-dev` directory:
   - Linux / macOS: `./create-plugin-simple.sh` (requires `perl`)
   - Windows: `create-plugin-simple.bat`
2. Answer the questions: plugin identifier, description, name, icon, packaging type, whether the plugin has an action
   for a device and a settings page, whether a separate settings permission is required, and the port
   for development.
3. The script creates the plugin in `plugins/<id>` from the template `templates/simple`
   and adds it to `plugins/pom.xml` and `server/pom.xml` before the `@@PLUGIN-GENERATOR` markers (a dependency in `server/pom.xml` is only added for JAR packaging).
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

To run the plugin front-end in development mode, see [FRONTEND_DEV_GUIDE.md](../FRONTEND_DEV_GUIDE.md).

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

The plugin packaging option is asked by the plugin generation script. Under the hood, it is managed by the `<packaging>` tag in the plugin's `pom.xml` file.

- WAR (default)
The plugin is built as a standalone WAR file and accompanied by its XML config file. This option can be used to deliver plugins to your users.

- JAR
The plugin is included in the Headwind MDM WAR file. This option is mostly used for plugins developed by the Headwind MDM team.

## Building as WAR

To build the plugin as WAR:
- Check the plugin dependency in `server/pom.xml` and remove (comment) if exists.
- run the command in the plugin directory:

    mvn install
	
The target ZIP file (including the WAR file and the XML config, ready to be deployed in the `TOMCAT_HOME` directory) will appear in the `target` directory.

## Deploying the plugin

**Applicable to Headwind MDM web console 7.05 and above**

To deploy the plugin, copy it to the `/var/lib/tomcat11` directory and unzip.

The plugin should be available within a few seconds once Tomcat deploys the plugin web application. Reload the 
Headwind MDM web application to make the plugin available in **Functions** and **Settings** menus.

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


