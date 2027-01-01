"""Prepare the Tomcat 11 context without rewriting passwords or unrelated parameters."""
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

old, new, context = (arg.rstrip("/") for arg in sys.argv[1:])
war = Path(new) / "webapps" / (context + ".war")
if subprocess.call([sys.executable, "-I", "install/check-war.py", war]):
    sys.exit(1)

relative = Path("conf/Catalina/localhost") / (context + ".xml")
tree = ET.parse(Path(old) / relative, ET.XMLParser(target=ET.TreeBuilder(insert_comments=True)))
params = {p.get("name"): p for p in tree.findall("Parameter")}


def setting(name, default=""):
    return params[name].get("value", "").strip() if name in params else default


def optional_setting(name):
    value = setting(name)
    return "" if len(value) > 3 and value.startswith("${") and value.endswith("}") else value


# Only work/ and ssl/ are copied. Keep custom storage and its templates in place.
moved = re.compile("^(file://)?" + re.escape(old) + "/(?=(?:work|ssl)(?:/|$))")
for name in ("base.directory", "files.directory", "plugins.files.directory", "log4j.config",
             "logback.config", "ssl.pem.key.path", "ssl.pem.cert.path", "ssl.pem.config.path", "mqtt.ca.path",
             "email.recovery.subj", "email.recovery.body", "email.signup.subj", "email.signup.body",
             "email.signup.complete.subj", "email.signup.complete.body", "sql.init.script.path"):
    if name in params and ".." not in Path(setting(name)).parts:
        params[name].set("value", moved.sub(lambda m: (m.group(1) or "") + new + "/", setting(name)))
if "log4j.config" in params:
    if "logback.config" in params:
        tree.getroot().remove(params["log4j.config"])
    else:
        params["log4j.config"].set("name", "logback.config")
        params["log4j.config"].set("value", setting("log4j.config").replace("log4j-hmdm.xml", "logback-hmdm.xml"))

# Require a fresh application signal even if the old work tree contains an install flag.
signal = "initialization.completion.signal.file"
if signal not in params:
    params[signal] = ET.SubElement(tree.getroot(), "Parameter", name=signal)
params[signal].set("value", new + "/temp/hmdm_install_flag")

mode = optional_setting("mqtt.external").lower() or "0"
if mode not in ("0", "1", "true", "false"):
    sys.exit("Invalid mqtt.external. Use 0, 1, true or false.")
external = mode in ("true", "1")
server = optional_setting("mqtt.server.uri")
if server and external and optional_setting("mqtt.auth").lower() in ("true", "1"):
    # NotificationMqttConfigModule treats only this exact password placeholder as unset.
    password = params.get("mqtt.admin.password", {}).get("value", "")
    if not password.strip() or password == "${mqtt.admin.password}":
        sys.exit("mqtt.admin.password is required for authenticated external MQTT")

env = dict(os.environ, MQTT_SERVER_URI=server, MQTT_DEVICE_URI=optional_setting("mqtt.device.uri"))
check = subprocess.run([sys.executable, "-I", "install/check-mqtt-uri.py"], env=env, stdout=subprocess.PIPE)
if check.returncode:
    sys.exit(1)


def preflight_path(path):
    # The work tree is copied after this preflight, so inspect the source file.
    if path.startswith(new + "/work/"):
        path = old + path[len(new):]
    return Path(path)


paths = []
tls_port = check.stdout.decode().strip()
if tls_port and not external:
    paths.extend(["ssl.pem.key.path", "ssl.pem.cert.path"])
if optional_setting("mqtt.ca.path"):
    paths.append("mqtt.ca.path")
for name in paths:
    path = preflight_path(optional_setting(name))
    if not path.is_file() or subprocess.call(["runuser", "-u", "tomcat", "--", "test", "-r", path]):
        sys.exit(f"Tomcat cannot read {name}")

if tls_port and not external:
    config = preflight_path(optional_setting("ssl.pem.config.path") or f"{new}/temp/hmdm-mqtt-{tls_port}.pemcfg")
    if config.exists() and any(config.samefile(preflight_path(optional_setting(name)))
                               for name in ("ssl.pem.key.path", "ssl.pem.cert.path")):
        sys.exit("ssl.pem.config.path must be separate from the key and certificate")

# Keep the core and installed updater on the same storage directory.
if "files.directory" not in params:
    params["files.directory"] = ET.SubElement(tree.getroot(), "Parameter", name="files.directory")
files = optional_setting("files.directory") or new + "/work/files"
params["files.directory"].set("value", files)
tree.write(Path(new) / relative, encoding="utf-8", xml_declaration=True)
print(files)
