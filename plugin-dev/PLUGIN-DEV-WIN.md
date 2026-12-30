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

The WAR embeds its context descriptor. For a non-ROOT core, follow the
[standalone deployment instructions](README.md#building-as-war).
From the repository root, run the following command with your plugin ID.

    dev-win\deploy-plugin.bat pluginid

The deployment takes a few seconds. After the plugin is deployed, reload the page at `http://localhost:8080` - you should see the new entry in **Settings** and **Functions** menus.

## Redeploy after making changes

The AI-assisted development flow may exclude the IDE. After making changes, rebuild the plugin, running commands:

```
cd C:\Projects\hmdm-server-v7\plugins\pluginid
mvn install
```

From the repository root run `dev-win\deploy-plugin.bat pluginid` again.

## Deploy via IDEA and debug the back-end

### Open the project in IntelliJ IDEA

Run IntelliJ IDEA from the Windows start menu, and open the `C:\Projects\hmdm-server-v7` directory (the whole project, not the plugin directory).

If the plugin was created while the project was open, click **Reload All Maven Projects** in the **Maven** tool window. The plugin must appear in the list of modules.

### Integrate the plugin deployment script

In IntelliJ IDEA main menu, open **File → Settings → Tools → External Tools → +**.

Name: **Deploy pluginid**

Program: **cmd.exe**

Arguments: **/c dev-win\deploy-plugin.bat pluginid**

Working directory: **\$ProjectFileDir\$**

### Create the remote debug configuration

In IntelliJ IDEA main menu, open **Run → Edit Configurations → + → Remote JVM Debug**.

Name: **Plugin pluginid**

Leave all fields as default (Debugger mode: **Attach to remote JVM**, Transport: **Socket**, Host: **localhost**, Port: **5005**).

Use module classpath: **pluginid**

Before Launch (keep this order):

- Run Maven Goal

Working directory: `C:\Projects\hmdm-server-v7\plugins\pluginid`

Command line:

```
install -DskipTests
```

- Run External Tool

```
Deploy pluginid
```

*Make sure the Maven working directory is the plugin directory. If it is the project root, the whole project is rebuilt on each launch.*

### Launch the debug session

If the core debug session (**Tomcat**) is active, stop it first: Tomcat accepts only one debugger at a time.

Select the **Plugin pluginid** configuration and click `Debug`. IDEA builds the plugin, copies the WAR file to Tomcat, and attaches the debugger. Tomcat then redeploys the plugin, which may take several seconds more.

To check that debugging works:

- Set a breakpoint in the `license()` method of `plugins\pluginid\src\main\java\com\hmdm\plugins\pluginid\rest\<Pluginid>Resource.java`.
- Open **http://localhost:8080** in the browser and log in.

IDEA should stop at the breakpoint.

You can debug the core in the same session, too: breakpoints in the core classes work as long as the deployed `ROOT.war` was built from the same source code.

### Troubleshooting

If you don't see the plugin entry in the Headwind MDM console, try one of the following:

- Sign out and sign in back.
- Reload the web application (**Ctrl-F5** in Chrome).

## Debug the front-end

Follow the [frontend guide](../BUILD.md#frontend-development) to run the
core and the plugin on their assigned development ports.
