# Setting up the development environment on Windows

## Install packages required to build and run Headwind MDM

### Git

Run in the command line:

    winget install --id Git.Git -e --source winget

Open and close the command line, then check that  Git is installed.

    git --version

### Java

Run in the command line:

    winget install --id Microsoft.OpenJDK.17 -e --source winget

Open and close the command line, then check that Java is installed.

    java --version

### Maven

Create a directory for tools installed from external sources.

    mkdir C:\Tools

Download the binary ZIP archive from the website https://maven.apache.org/download.cgi and unpack it in C:\Tools.

Add Maven in the environment. Click `Win+R` and run

    sysdm.cpl

Open `Advanced → Environment Variables` and add the following system variable:

    MAVEN_HOME=C:\Tools\apache-maven-<version>

Also, add the Maven path to the `PATH` variable:

    C:\Tools\apache-maven-<version>\bin

(replace <version> with your version of Maven)

If everything is set up correctly, you must be able to run Maven in another console.

    mvn --version

### Tomcat

 - Download Tomcat
   
   On https://tomcat.apache.org/download-10.cgi, in **Binary Distributions - Core**, choose **64-bit Windows ZIP**.

 - Create the directory `C:\tools\tomcat10` and unpack the archive contents to that directory.

 - Set it up as a Windows service and mark it as automatically starting.

```
cd /d C:\Tools\Tomcat10\bin
service.bat install Tomcat10
sc config Tomcat10 start= auto
```
 - Turn on debugging

Open the service settings:

```   
tomcat10w.exe //ES//Tomcat10
```

Add the following line to **Java Options**:

```
-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=localhost:5005
```

Increase the memofy limits:

Initial memory pool: **512 Mb**
Maximum memory pool: **2048 Mb**

Click **Apply** to apply settings, then **OK** to close.

 - Start Tomcat

 ```
 net start Tomcat10
 ```

Check that the following page works:  http://localhost:8080/

Also, check that the debug port is available:

```
netstat -ano | findstr :5005
```

 - Set the `CATALINA_HOME` variable

 Click **Win+R** and run the command:

     SystemPropertiesAdvanced.exe

Click "Environment Variables" and add the following system variable:

    CATALINA_HOME=C:\Tools\Tomcat10

### PostgreSQL

Unlike Tomcat, PostgreSQL can be installed via `winget`. 

 - Run the following command to install PostgreSQL 16:

    winget install --id PostgreSQL.PostgreSQL.16 -e --source winget --interactive

*If the installer won't ask for the password, use `postgres:postgres` as the default user and password.*

 - Add PostgreSQL to `PATH`.

Click **Win+R** and run the command:

    SystemPropertiesAdvanced.exe

Click "Environment Variables" and add the following path to the `PATH` variable:

    C:\Program Files\PostgreSQL\16\bin

 - Create the database for Headwind MDM

```
psql -U postgres
```

In the PostgreSQL console, run the commands

```
CREATE USER hmdm WITH PASSWORD 'changeme';
CREATE DATABASE hmdm WITH OWNER=hmdm;
\q
```

**Notice: the same password should be set in the `server/build.properties` file.**

 - Dump the database from an existing Headwind MDM site and copy it to the development environment.

```
psql -U hmdm hmdm < existing_db_dump.sql
```

**This is an important step because Headwind MDM installer includes the database initialization script, which fills the database with sample values and makes Headwind MDM ready to use. If you didn't install Headwind MDM yet, [here is the instruction](https://h-mdm.com/advanced-web-panel-installation/).**

### IntelliJ IDEA Community

Run the following command to install IntellJ IDEA:

    winget install --id JetBrains.IntelliJIDEA -e --source winget


## Prepare the project

### Create the project directory and clone the source code

    cd \
    mkdir Projects
    cd Projects
    git clone https://github.com/h-mdm/hmdm-server-v7
    cd hmdm-server-v7

### Build the project

    copy server\build.properties.example server\build.properties
    mvn install

The first build takes 10-30 minutes, you should get a **BUILD SUCCESS** message and a location of the web application (WAR) file. The web application should be deployed via Tomcat.

### Deploy the project

 - Remove the default Tomcat app to avoid deployment issues

```
net stop Tomcat10
rmdir /S /Q "%CATALINA_HOME%\webapps\ROOT"
net start Tomcat10
```

 - Run the deployment script

```
dev-win\deploy-all.bat
```

 - Open `http://localhost:8080`, this page should open Headwind MDM (deployment may take several seconds).

## Development workflow

*Notice: this workflow allows you to debug the back-end (Java code) only. This might be enough for AI-assisted development.*

*For manual front-end development, you may need to run the core and the developed plugin front-end in developer mode. See [FRONTEND_DEV_GUIDE.md](FRONTEND_DEV_GUIDE.md) for details.*

### Open the project in IntelliJ IDEA

Run IntelliJ IDEA from the Windows start menu, and open the `C:\Projects\hmdm-server-v7` directory.

### Integrate the deployment script

In IntelliJ IDEA main menu, open **File → Settings → Tools → External Tools → +**.

Name: **Deploy to Tomcat**

Program: **cmd.exe**

Arguments: **/c dev-win\deploy-war.bat**

Working directory: **\$ProjectFileDir\$**

### Create the remote debug configuration

In IntelliJ IDEA main menu, open **Run → Edit Configurations → + → Remote JVM Debug**.

Name: **Tomcat**

Leave all fields as default (Debugger mode: **Attach to remote JVM**, Transport: **Socket**, Host: **localhost**, Port: **5005**).

Use module classpath: **server**

Before Launch: 

- Run Maven Goal

```
install -DskipTests
```

- Run External Tool

``` 
Deploy to Tomcat
```

### 8. HotSwap - update code without redeploying (optional)

To speed up deployment, open **Settings → Build, Execution, Deployment → Debugger → HotSwap**, and set **Reload classes after compilation → Always**.

After changing the code during the debug session, click **Ctrl-F9** to compile updated classes and upload them to the active JVM.

### Launch project in IntelliJ IDEA

Click `Debug`. 

*If you get an error "Project SDK is not configured", click "Configure" and choose the SDK.*

The first build may take a long time, subsequent runs must be faster.

Once the deployment finishes, you'll see that the debug session is active. Open **http://localhost:8080** in the browser window to start debugging. Breakpoints and other debug options should work.

If you encounter rebuilding the server module frontend each time you run the debugger, this is because IDEA touches the `server/pom.xml` file.

To fix the issue, exclude the date check from the `server/pom.xml` file by removing this line:

    <srcfiles dir="${project.basedir}" includes="pom.xml"/>

Notice: this has a side effect: changing the server module version won't trigger the rebuilding of the front-end, so this option isn't included in the code by default.

## Debugging the front-end (TypeScript)

To run Headwind MDM front-end in debug mode, you need to install **Node.js** and **pnpm**.

### Installing Node and PNPM

In the command line prompt, run the command:

    winget install --id OpenJS.NodeJS.LTS -e

Check the installation by opening a new command-line window and running:

    node --version
    npm --version

Install **pnpm**:

    npm install -g pnpm

Check the installation:

    pnpm --version

### Running Headwind MDM core in debug mode

In debug mode, the back-end is running on port 8080 (Tomcat), whereas the front-end is running via **pnpm** on a separate port. See more details in [this document](FRONTEND_DEV_GUIDE.md).

You can also deploy the back-end in IDEA by using the technique from the previous section.

The recommended browser for debugging the front-end is **Chrome**.

Install the dependencies (need to run only at first start):

```
cd server\src\main\web
pnpm install
```

Run the application:

    pnpm run start

This will start application in development mode at `http://localhost:4200`.

To be able to open the front-end on a separate port, run Chrome with an option disabling CORS errors.

```
mkdir C:\Tools\ChromeDev
"C:\Program Files\Google\Chrome\Application\chrome.exe" --disable-web-security --disable-site-isolation-trials --user-data-dir="C:\Tools\ChromeDev"
```

Once done, open `http://localhost:4200` and use the Chrome developer console to trace TypeScript errors.

Notice: in debug mode, the web panel will contain the core module only (no plugins). See [this document](FRONTEND_DEV_GUIDE.md) on how to connect plugins (generally, you don't need them when debugging the core module).