# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements. See the NOTICE file distributed with
# this work for additional information regarding copyright ownership.
# The ASF licenses this file to You under the Apache License, Version 2.0
# (the "License"); you may not use this file except in compliance with
# the License. You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Check TomEE versions in tracked POMs regardless of the active Maven profiles."""

import subprocess
import sys
import xml.etree.ElementTree as ET


def read_pom(path):
    root = ET.parse(path).getroot()
    for element in root.iter():
        element.tag = element.tag.split("}")[-1]
    return root


def group_id(pom):
    return pom.findtext("groupId") or pom.findtext("parent/groupId")


def expect(path, field, actual, *allowed):
    if actual not in allowed:
        errors.append(f"{path}: {field} is {actual!r}, expected {' or '.join(allowed)}")


paths = subprocess.check_output(["git", "ls-files", "-z", "pom.xml", "*/pom.xml"], text=True)
poms = {path: read_pom(path) for path in paths.split("\0") if path}
root_revision = poms["pom.xml"].find("properties/revision")
revision = root_revision.text if root_revision is not None else None
if not revision or "${" in revision:
    sys.exit("pom.xml must define a concrete revision")

modules = {(group_id(pom), pom.findtext("artifactId")) for pom in poms.values()}
errors = []
for path, pom in poms.items():
    archetype = "/archetype-resources/" in path
    example = path.startswith("examples/") and path != "examples/pom.xml"
    if archetype:
        expect(path, "project version", pom.findtext("version"), "${version}")
    else:
        expected = revision if example else "${revision}"
        standalone = example and pom.find("parent") is None
        if path != "pom.xml" and not standalone:
            expect(path, "parent version", pom.findtext("parent/version"), expected)
        if path == "pom.xml" or standalone or pom.find("version") is not None:
            expect(path, "project version", pom.findtext("version"), expected)

    for node in pom.iter():
        if node.tag == "revision" and node is not root_revision:
            errors.append(f"{path}: only the root POM defines revision")
        if node.tag in ("tomee.version", "version.tomee", "tomee.test.version", "openejb.test.version"):
            expect(path, node.tag, node.text, "${project.version}")
        if node.tag == "tomeeVersion" or node.findtext("name") == "tomee.version":
            value = node.text if node.tag == "tomeeVersion" else node.findtext("value")
            expect(path, "TomEE configuration", value, "${project.version}", "${tomee.version}")
        if node.tag == "file" and path.endswith("-shade/pom.xml") and (node.text or "").endswith(".jar"):
            expect(path, "shaded JAR", node.text, "${project.build.directory}/${project.build.finalName}.jar")

        version = node.findtext("version")
        if version is None or node.tag in ("project", "parent"):
            continue
        group = node.findtext("groupId")
        if group == "${project.groupId}":
            group = group_id(pom)
        artifact = node.findtext("artifactId")
        if (group, artifact) not in modules:
            continue
        # Failsafe uses a released JAXB runtime before the reactor artifacts are available.
        if path == "tomee/apache-tomee/pom.xml" and artifact == "jaxb-runtime" and version == "8.0.10":
            continue
        if archetype:
            expect(path, artifact, version, "[TOMEE]", "[OPENEJB]")
        elif example:
            expect(path, artifact, version, "${project.version}")
        else:
            expect(path, artifact, version, "${project.version}", "${project.parent.version}", "${tomee.version}")

if errors:
    sys.exit("\n".join(errors))
print(f"Checked {len(poms)} tracked POMs against TomEE {revision}")
