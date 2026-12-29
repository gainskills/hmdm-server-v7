"""Check the staged archive before stopping Tomcat."""
import sys
from zipfile import BadZipFile, ZipFile
import xml.etree.ElementTree as ET

INITIALIZER = "com.hmdm.guice.Initializer"

try:
    with ZipFile(sys.argv[1]) as war:
        descriptor = ET.fromstring(war.read("WEB-INF/web.xml"))
        if (descriptor.tag.split("}")[-1] != "web-app"
                or not any((node.text or "").strip() == INITIALIZER
                           for node in descriptor.findall("{*}listener/{*}listener-class"))
                or "WEB-INF/classes/com/hmdm/guice/Initializer.class" not in war.namelist()
                or war.testzip()):
            sys.exit("Invalid Headwind MDM WAR")
except (BadZipFile, KeyError, ET.ParseError, RuntimeError):
    sys.exit("Invalid Headwind MDM WAR")
