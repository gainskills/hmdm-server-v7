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

Answer the script questions, then build Headwind MDM as suggested by the script.

```
cd ..
mvn install
```

