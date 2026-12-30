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

The recommended operating system for the deployment of Headwind MDM is
Ubuntu Linux (24.04 LTS).

Here's the deployment workflow:

- Clone the project and follow the [build instructions](BUILD.md#build-instructions)
- Deploy the built artifact to Tomcat using the installer script
- Sign in to the web panel and generate a provisioning QR code
- Factory-reset your Android device and tap the welcome screen 6 times
- Scan the QR code to install the Headwind MDM mobile agent

Run `./release.sh` from a configured checkout to create a [deployment ZIP](BUILD.md#release-archive)
for [Ubuntu or a custom Docker image](install/README.md).

## Security configuration

Set these optional `<Parameter>` entries inside the deployed core application's
Tomcat `<Context>` (`conf/Catalina/localhost/ROOT.xml` for a root deployment,
or `mdm.xml` for `/mdm`). See the [deployment template](install/context_template.xml)
for the full set of parameters. Adapt the example addresses before enabling the
filters, and restart Tomcat after editing the descriptor.

```xml
<Parameter name="proxy.addresses" value="192.0.2.10"/>
<Parameter name="proxy.ip.header" value="X-Real-IP"/>
<Parameter name="device.allowed.address" value="198.51.100.0/24,203.0.113.20"/>
<Parameter name="ui.allowed.address" value="203.0.113.20"/>
```

| Parameter | What it controls |
| --- | --- |
| `proxy.addresses` | Comma-separated IP addresses of trusted reverse proxies as seen by Tomcat. Headwind also trusts forwarding headers when the peer address matches the connector's local address. |
| `proxy.ip.header` | Header used to identify the client for IP checks and application reporting. Defaults to `X-Real-IP`. If the header is absent or blank, Headwind uses the connection's peer address. |
| `device.allowed.address` | Comma-separated IP addresses or CIDR ranges for the core `/rest/public/*` routes, device notification and long-polling requests, and `/files/*` downloads. The public REST filter also covers panel endpoints under `/rest/public/*`, such as login. |
| `ui.allowed.address` | Comma-separated IP addresses or CIDR ranges for the panel, including panel-only public endpoints and the core private REST API. Set network rules separately for any standalone plugin routes with their own access controls. |

An unset or empty allowlist adds no IP restriction. If you enable both lists,
include administrators' addresses in both so they can sign in. Test panel login,
device sync and APK downloads from allowed and disallowed networks before rollout.

At the trusted proxy, overwrite the selected header with the verified client IP
and restrict direct access to Tomcat where practical. If using `X-Forwarded-For`,
Headwind reads its first entry, so rebuild the header at the trust boundary and
ensure the first entry is the verified client IP. Keep HTTPS enabled for the
panel and device API.

For exposed MQTT, keep authentication enabled (`mqtt.auth=1`) and use TLS.
Embedded MQTT uses an `ssl://` value for `mqtt.server.uri` with the Tomcat-readable
`ssl.pem.key.path` and `ssl.pem.cert.path` parameters. Configure authentication,
TLS and network access on the broker itself in [external Mosquitto mode](install/mosquitto/README.md).
The HTTP allowlists do not apply to MQTT. Embedded Artemis caps the broker idle
timeout at a nominal 16 minutes; external brokers enforce their own timeouts.
If devices use HTTP long polling, keep the reverse proxy's upstream read timeout
above `polling.timeout` (60 seconds by default).

## Frontend development

The Angular shell loads plugins through Native Federation. With the backend
running, build `hmdm-ui-kit` first, then start the shell and only the plugins
you need. Open `http://localhost:4200/`. See the [local commands and ports](BUILD.md#frontend-development)
and [plugin generator](plugin-dev/README.md#adding-a-new-plugin).

## Operating a large fleet

The server recalculates device status in batches on startup. If the background
queue rejects a status update, the server schedules a recovery scan. This scan
only recomputes status and never resends device commands. While updates are
pending, the visible dashboard refreshes with increasing delays up to 32 seconds.
For sustained load, check PostgreSQL query time, JVM allocation and background queue pressure
before increasing concurrency. Log uploads can return an error when the queue
is full. A successful push request means the server accepted the work.
If a bulk send fails, some devices may already have received it. Check
delivery before resending.

The optional Linux `cpu_monitor.sh` uses systemd and procfs. Set
`TOMCAT_SERVICE=tomcat11` explicitly on hosts with multiple Tomcat instances.
It can **restart the service** after three consecutive five-second samples
above 200% CPU, with an hour between restart attempts. Two fully busy cores can be
normal during startup. Review the threshold for your workload before enabling
the script. Monitor hardware temperatures and throttling through the host's
thermal management tools separately.

## How to migrate from version 5?

Back up PostgreSQL and your installation first. For Ubuntu installations on
Tomcat 9, review the [upgrade instructions](BUILD.md#upgrading-an-existing-installation)
and run `sudo bash migrate.sh` from the built release directory. Migration installs
Tomcat 11 and backs up the old connector configuration. Review HTTPS settings
and keep AJP disabled.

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
 - Two-factor authentication
 - Multi-tenant operation
 - Self-signup
 - LDAP-based user authentication
 - Rebranding
 - Cloud-based automatic generation of platform-signed builds

More details here: https://h-mdm.com/headwind-mdm-version-comparison/

If you're interested in the Enterprise license, please [contact the sales team](https://h-mdm.com/contact-us).

## Feedback

### Setup inquiries and how-tos

If you're struggling with the system setup, take a look at our Q&A forum: https://qa.h-mdm.com. 

The forum is indexed by Google and AI. If you can't find an answer to your question, sign up and
submit your question on the forum.

### Bug reports, feature requests, and security issues

Please report bugs, request for new features, and submit security issues
and vulnerabilities on [Headwind MDM website](https://h-mdm.com/contact-us) 
or [GitHub](https://github.com/h-mdm/hmdm-server-v7/issues).

## Contributing

Headwind MDM team acknowledges our contributors. To ensure your efforts to be processed as quickly as possible, we kindly ask you to follow these rules.

 - Contact us and send us the contribution request

**IMPORTANT: Pull requests without prior consent to contribution will be rejected!**

 - Clone and build the project, test it by granting device owner permissions by the adb utility.
 - Pull the changes to the repository as a contributor branch
 - Submit a pull request.

**IMPORTANT: please provide the commit description:**

    – Which use case or feature is covered
    – Testing instructions

**Please do not merge multiple features into one commit unless agreed with 
our team. Each feature or bugfix is reviewed independently, so merging 
multiple features into one commit makes this process difficult to manage.**

 - Once accepted, the new feature will become available in the next release (2-4 weeks).


