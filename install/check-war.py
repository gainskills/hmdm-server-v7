"""Check the staged archive before stopping Tomcat."""
import sys
from zipfile import BadZipFile, ZipFile
import xml.etree.ElementTree as ET

try:
    with ZipFile(sys.argv[1]) as war:
        descriptor = ET.fromstring(war.read("WEB-INF/web.xml"))
        if descriptor.tag.split("}")[-1] != "web-app" or war.testzip():
            sys.exit("Invalid Headwind MDM WAR")
except (BadZipFile, KeyError, ET.ParseError, RuntimeError):
    sys.exit("Invalid Headwind MDM WAR")
