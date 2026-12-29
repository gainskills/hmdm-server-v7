# Setting up the plugin development environment on Windows

## Prepare the core development environment

Follow [this instruction](../dev-win/DEV-WIN.md) to set up the core development environment.

Check items in this checklist:

- Headwind MDM works on `http://localhost:8080`
- IntelliJ IDEA can build and run the Headwind MDM core module

## Initialize the new plugin

In the command line prompt, run these commands:

```
cd C:\Projects\hmdm-server-v7\plugin-dev
create-plugin-simple.bat
```

Answer the script questions (keep the packaging type as **war** as suggested), then build Headwind MDM as suggested by the script.

```
cd ..
mvn install
```

## Deploy the new plugin

To deploy the new plugin, you need to:
- Copy the XML context (configuration) file to `%CATALINA_HOME%\conf\Catalina\localhost\plugins#pluginid.xml`
- Copy the WAR file to `%CATALINA_HOME%\webapps`.

This could be done by unzipping the file `plugins\pluginid\target\pluginid-X.X.X.zip` (X.X.X is the plugin version, defaults to 0.1.0) in the `%CATALINA_HOME%` directory.

Alternatively, use the deployment command (replace `pluginid` with the plugin identifier):

```
cd C:\Projects\hmdm-server-v7
dev-win\deploy-plugin.bat pluginid

copy plugins\pluginid\target\context.xml %CATALINA_HOME%\conf\Catalina\localhost\plugins#pluginid.xml
copy plugins\pluginid\target\pluginid-0.1.0.war %CATALINA_HOME%\webapps\plugins#pluginid.war
```

The deployment takes a few seconds. After the plugin is deployed, reload the page at `http://localhost:8080` - you should see the new entry in **Settings** and **Functions** menus.

## Redeploy after making changes

The AI-assisted development flow may exclude the IDE. After making changes, rebuild the plugin, running commands:

```
cd C:\Projects\hmdm-server-v7\plugins\pluginid
mvn install
```

After the successful build, deploy changes by running the script

    deploy-pluginid.bat

This script copies the WAR file 

## Deploy via IDEA and debug the back-end



## Debug the front-end

In debug mode, the back-end is running on port 8080 (Tomcat), whereas the front-end core and plugins are running via **pnpm** on separate ports. See more details in the [front-end dev guide](..\FRONTEND_DEV_GUIDE.md).

The recommended browser for debugging the front-end is **Chrome**.

To run the plugin front-end in debug mode, first run the core in debug mode. See the section **Running Headwind MDM core in debug mode** in the [core developer manual](..\dev-win\DEV-WIN.md).

Once done, run the plugin front-end via **pnpm** in the same way:

```
cd plugins\pluginid\src\main\web
pnpm run start
```

This will start application in development mode (the port specified at the plugin creation time is used, you don't need to specify it in the URL explicitily).

Open the Chrome with disabled CORS (see how to in the [core developer manual](..\dev-win\DEV-WIN.md)), and open `http://localhost:4200`. 

The web console will contain the core module and a single plugin (the one being debugged). Use the Chrome developer console to trace TypeScript errors.
