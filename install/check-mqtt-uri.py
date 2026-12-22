"""Validate installer overrides before database changes. Match DeviceMqttUrl.normalize."""
import ipaddress
import os
import re
import sys


def validate(value, legacy):
    if not value:
        return
    if legacy and "://" not in value:
        value = "tcp://" + value
    match = re.fullmatch(r"(tcp|ssl|mqtt|mqtts)://(\[[a-f0-9:.]+(?:%[a-z0-9_.]+)?\]|[a-z0-9.-]+)(?::([0-9]+))?",
                         value, re.IGNORECASE | re.ASCII)
    if not match:
        raise ValueError
    scheme, host, port = match.groups()
    if port and not 1 <= int(port) <= 65535:
        raise ValueError
    if host.startswith("["):
        ipaddress.IPv6Address(host[1:-1].partition("%")[0])
    else:
        labels = (host[:-1] if host.endswith(".") else host).split(".")
        if not all(re.fullmatch(r"[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?", label)
                   for label in labels):
            raise ValueError
        if len(labels) > 1 and not labels[-1][0].isalpha():
            ipaddress.IPv4Address(host)
    if legacy and scheme.lower() in ("ssl", "mqtts"):
        print(int(port or 8883))


for name in ("MQTT_SERVER_URI", "MQTT_DEVICE_URI"):
    try:
        validate(os.environ.get(name, ""), name == "MQTT_SERVER_URI")
    except ValueError:
        sys.exit(f"Invalid {name}. Check the scheme, host and port.")
