#!/usr/bin/env python3
"""Merge only the scenario overlay, without editing either source manifest."""
import copy
import sys
import xml.etree.ElementTree as ET

ANDROID = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", ANDROID)
base = ET.parse(sys.argv[1])
overlay = ET.parse(sys.argv[2]).getroot()
application = base.getroot().find("application")
if application is None:
    raise SystemExit("Production manifest has no application")
for item in overlay:
    if item.tag == "application":
        application.attrib.update(item.attrib)
        application.extend(copy.deepcopy(list(item)))
    else:
        base.getroot().append(copy.deepcopy(item))
application.set(f"{{{ANDROID}}}debuggable", "true")
application.set(f"{{{ANDROID}}}testOnly", "true")
application.set(f"{{{ANDROID}}}label", "GlassBridge (Scenario)")
base.write(sys.argv[3], encoding="utf-8", xml_declaration=True)
