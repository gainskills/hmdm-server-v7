# Headwind MDM - Open Source Android Device Management Platform

Start managing your company's fleet of mobile devices in minutes. Install 
business apps, configure policies and restrictions, and monitor device 
status. The platform is the perfect choice for corporate Android solution 
developers and businesses with field workers or those managing standalone 
Android devices.

(c) 2026 [h-mdm.com](https://h-mdm.com)

## Why choose Headwind MDM?

 - Autonomous, self-hosted, and secure MDM platform.
 - Fast deployment and a straightforward device management workflow.
 - Open source server and mobile agent.
 - Works in closed (air-gapped) networks.
 - Designed for Android Enterprise and AOSP devices.
 - Integrates with custom AOSP ROMs.

## What's new in version 7?

In this major release, we have updated the technology stack by migrating 
to modern, actively maintained platforms and libraries:
 - Java (OpenJDK 25; required on server and standalone plugin hosts)
 - Tomcat 11 with current security updates (required on server and standalone plugin hosts)
 - Angular 22

**Improved Plugin system.** In this version, plugins can be developed 
and packaged as standalone WAR files, eliminating the need to rebuild 
the entire project for each custom plugin. Developers can create new 
plugins using the Community Edition and distribute them to Enterprise 
customers.

**Alerts.** The web console now receives backend alerts over 
WebSockets and displays them instantly as pop-up notifications.

**Shared libraries.** Most libraries used by Headwind MDM are now 
deployed in the Tomcat `lib` directory, significantly reducing the 
size of web application updates.

## Quick start

Choose the guide for your starting point.

- **Release ZIP** — follow the [deployment guide](install/README.md) for Ubuntu
  or Docker. It ships as `hmdm-install/README.md` in the archive.
- **Source checkout** — follow the [build instructions](BUILD.md#build-instructions)
  and [create a release](BUILD.md#release-archive).
- **Existing server** — review [compatibility changes](BUILD.md#upgrading-an-existing-installation)
  and the [upgrade procedure](install/README.md#upgrades). Back up the database
  before upgrading. The fresh installer can erase existing data.

After installation, change the default administrator password and generate a
provisioning QR code in the web console. On a new or factory-reset Android
device, tap the welcome screen six times and scan the code.

## Security configuration

Use the [deployment guide](install/README.md#network-access-and-proxies) for
HTTPS, trusted proxies, HTTP allowlists and MQTT network controls. The
[context template](install/context_template.xml) lists the deployment parameters.

### Multi-factor authentication (MFA)

See [MFA deployment and enrollment](install/README.md#multi-factor-authentication-mfa)
for the encryption key, console settings, lost authenticators and retry limits.

### Password recovery and signup links

See [recovery and signup operations](install/README.md#recovery-and-signup-operations)
for link expiry, cross-account sign-out and failed signup recovery.

### Fail2ban

The [Fail2ban setup](install/README.md#fail2ban) covers audit logs, a filter and
jail, validation, unbanning, and reverse-proxy/Docker caveats.

### Rotating `hash.secret` (`SHARED_SECRET`)

Follow the [coordinated rotation procedure](install/README.md#rotating-hashsecret-shared_secret).
Changing only the server secret can lock deployed launchers out.

## Frontend development

See [local commands and ports](BUILD.md#frontend-development) for the Angular
shell and Native Federation remotes, or the [plugin generator](plugin-dev/README.md#adding-a-new-plugin)
to create a plugin.

## Operating a large fleet

See [fleet operations](install/README.md#operating-a-large-fleet) for report-age
status, bulk changes, plugin defaults, overload behavior and CPU monitoring.

## How to migrate from version 5?

For Ubuntu installations running Tomcat 9, follow the
[Tomcat 9 migration procedure](install/README.md#tomcat-9-migration).
Review the [compatibility changes](BUILD.md#upgrading-an-existing-installation)
before starting.

## Features

 - QR-code-based provisioning of Android 7+ devices
 - Silent installation and updating of mobile applications
 - Operation in foreground (managed launcher) and background (agent) modes
 - Management of device policies (GPS, Wi-Fi, Bluetooth etc.) and restrictions
 - Device status monitoring
 - Collection of device information
 - Autonomous push notification system
 - Device management through push commands
 - Managed application configurations
 - Collection of application logs
 - Integration with third-party mobile apps
 - Built-in two-factor authentication (authenticator-app TOTP)
 - Extensible platform architecture allowing custom plugin development
 - REST API

The **Enterprise edition** of the platform provides additional features:

 - Restriction of available apps and settings (a "kid's shell" for employees)
 - Kiosk mode (COSU, single-task mode)
 - Running web applications in kiosk mode
 - Remote reboot, lock, and factory reset
 - Bulk device setup (import and export of device lists)
 - Device location tracking
 - Contact management
 - Collection of photos and other files from mobile devices (proof of work)
 - Remote control and screen mirroring
 - URL filtering and ad blocking
 - Multi-tenant operation
 - Self-signup
 - LDAP-based user authentication
 - Rebranding
 - Cloud-based automatic generation of platform-signed builds

Feature availability varies by edition. See the
[edition comparison](https://h-mdm.com/headwind-mdm-version-comparison/)
or [contact sales](https://h-mdm.com/contact-us).

## Feedback

Use the [Q&A forum](https://qa.h-mdm.com) for setup questions and
[GitHub issues](https://github.com/h-mdm/hmdm-server-v7/issues) for bugs and
feature requests. Report security concerns privately through the
[Headwind contact page](https://h-mdm.com/contact-us).

## Contributing

Contact the team before submitting a contribution. Pull requests require
prior agreement. Build and test your change, including device-owner behavior
where relevant. Submit a contributor branch with a description of the use
case and testing instructions. Keep each fix or feature in a separate commit
unless agreed otherwise.
