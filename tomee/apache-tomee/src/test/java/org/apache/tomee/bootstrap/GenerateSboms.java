/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.apache.tomee.bootstrap;

import org.apache.maven.model.License;
import org.apache.maven.model.Model;
import org.apache.maven.model.Organization;
import org.apache.maven.model.Parent;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.openejb.loader.Files;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;
import org.cyclonedx.Version;
import org.cyclonedx.exception.GeneratorException;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Dependency;
import org.cyclonedx.model.Hash;
import org.cyclonedx.model.LicenseChoice;
import org.cyclonedx.model.Metadata;
import org.cyclonedx.model.OrganizationalEntity;
import org.cyclonedx.model.license.Expression;
import org.cyclonedx.model.vulnerability.Vulnerability;
import org.cyclonedx.parsers.JsonParser;
import org.cyclonedx.util.BomUtils;
import org.cyclonedx.util.LicenseResolver;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Writes a CycloneDX SBOM for each TomEE distribution to
 * `target/apache-tomee-[version]-[distribution]-cyclonedx.json`.
 *
 * The SBOM lists every jar found in the finished distribution with the
 * checksums of that jar. The Maven coordinates come from {@link GenerateBoms},
 * licenses and suppliers from the poms in the local Maven repository.
 *
 * It also writes the VEX document `target/apache-tomee-[version]-vex.json` from
 * `src/main/vex/vex.json`. That file states which vulnerabilities TomEE fixes itself,
 * usually with a backport in a shaded jar, and has to be maintained by hand.
 *
 * The output only depends on the distributions, builds stay reproducible.
 */
class GenerateSboms {

    private static final Version SPEC_VERSION = Version.VERSION_16;
    private static final String APACHE_LICENSE = "Apache-2.0";

    /**
     * Reviewed SPDX expressions for artifacts whose pom has no exact license name, or only names the
     * ASF license although the jar bundles third-party content under other licenses. ATR reports
     * unknown names as Category X. Each expression follows the license the artifact's own
     * META-INF/NOTICE elects; everything not listed here keeps the license declared in its pom.
     */
    private static final Map<String, String> LICENSES = Map.ofEntries(
            Map.entry("org.apache.tomcat:tomcat-servlet-api", "Apache-2.0 AND CDDL-1.0 AND EPL-2.0"), // schemas, see its META-INF/LICENSE
            Map.entry("org.apache.xbean:xbean-asm9-shaded", "Apache-2.0 AND BSD-3-Clause"), // contains ASM
            Map.entry("org.bouncycastle:bcpkix-jdk18on", "MIT"),
            Map.entry("org.bouncycastle:bcprov-jdk18on", "MIT"),
            Map.entry("org.bouncycastle:bcutil-jdk18on", "MIT"),
            Map.entry("org.cryptacular:cryptacular", "Apache-2.0 OR LGPL-3.0-only"),
            Map.entry("org.hsqldb:hsqldb", "BSD-3-Clause"),
            Map.entry("org.objectweb.howl:howl", "BSD-2-Clause"),
            Map.entry("org.apache.tomee:jakartaee-api", "Apache-2.0 AND EPL-2.0"), // repackaged Jakarta API classes and schemas, see its META-INF/NOTICE.md
            Map.entry("org.apache.openjpa:openjpa", "Apache-2.0 AND CDDL-1.0 AND EPL-1.0 AND EPL-2.0"), // JPA/Jakarta Persistence schemas, see its META-INF/NOTICE
            Map.entry("org.apache.tomee:openejb-jee", "Apache-2.0 AND CDDL-1.0"), // Java EE schemas, see its META-INF/NOTICE
            Map.entry("org.apache.myfaces.core:myfaces-impl", "Apache-2.0 AND CDDL-1.0 AND EPL-2.0")); // bundles Facelets + glassfish's CDDL schemas; the EE 11 Jakarta schemas keep their EPL-2.0 header

    private final GenerateBoms.Repository repository;
    private final File localRepository;
    private final File target;
    private final Properties versions = new Properties();
    private final Bom vex;
    private String vexSource;

    /**
     * Links to the SBOMs which contain a component of the VEX document, by the reference of the component
     */
    private final Map<String, List<String>> bomLinks = new TreeMap<>();

    GenerateSboms(final GenerateBoms.Repository repository, final File localRepository, final File target, final File vex) {
        this.repository = repository;
        this.localRepository = localRepository;
        this.target = target;

        // filtered by Maven
        try (final InputStream in = GenerateSboms.class.getClassLoader().getResourceAsStream("sbom.properties")) {
            versions.load(in);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }

        this.vex = readVex(vex);
    }

    String projectVersion() {
        return versions.getProperty("project.version");
    }

    void write(final GenerateBoms.Distribution distribution) {
        final String projectVersion = versions.getProperty("project.version");
        final String classifier = distribution.getName().replace("tomee-", "");

        final Component tomee = new Component();
        tomee.setType(Component.Type.APPLICATION);
        tomee.setGroup("org.apache.tomee");
        tomee.setName("apache-tomee");
        tomee.setVersion(projectVersion);
        tomee.setDescription("Apache " + distribution.getDisplayName());
        tomee.setPurl("pkg:maven/org.apache.tomee/apache-tomee@" + projectVersion + "?classifier=" + classifier + "&type=zip");
        tomee.setBomRef(tomee.getPurl());
        tomee.setSupplier(apache());
        tomee.setLicenses(expression(APACHE_LICENSE));

        final TreeMap<String, Component> components = new TreeMap<>();
        for (final File jar : Files.collect(distribution.getInstall(), ".*\\.jar")) {
            final Component component = toComponent(jar);
            if (components.put(component.getBomRef(), component) != null) {
                throw new IllegalStateException(distribution.getName() + " contains " + component.getBomRef() + " twice");
            }
        }

        final Dependency contents = new Dependency(tomee.getBomRef());
        components.keySet().forEach(ref -> contents.addDependency(new Dependency(ref)));

        final Bom bom = new Bom();
        bom.setMetadata(metadata(tomee));
        bom.setComponents(new ArrayList<>(components.values()));
        bom.addDependency(contents);
        final UUID uuid = uuid(components.values().stream()
                .map(component -> component.getBomRef() + component.getHashes().get(0).getValue())
                .collect(Collectors.joining("\n", tomee.getBomRef() + "\n", "")));
        bom.setSerialNumber("urn:uuid:" + uuid);

        for (final Component patched : orEmpty(vex.getComponents())) {
            final Component component = components.get(patched.getBomRef());
            if (component != null) {
                component.setPedigree(patched.getPedigree());
                bomLinks.computeIfAbsent(patched.getBomRef(), key -> new ArrayList<>())
                        .add("urn:cdx:" + uuid + "/1#" + URLEncoder.encode(patched.getBomRef(), StandardCharsets.UTF_8));
            }
        }

        save(bom, new File(target, "apache-tomee-" + projectVersion + "-" + classifier + "-cyclonedx.json"));
    }

    /**
     * Has to be called after all SBOMs are written, the VEX document links to them.
     */
    void writeVex() {
        final String projectVersion = versions.getProperty("project.version");

        for (final Component component : orEmpty(vex.getComponents())) {
            if (!bomLinks.containsKey(component.getBomRef())) {
                throw new IllegalStateException(component.getBomRef()
                        + " in vex.json is not part of any distribution anymore");
            }
        }

        for (final Vulnerability vulnerability : orEmpty(vex.getVulnerabilities())) {
            final List<Vulnerability.Affect> affects = new ArrayList<>(orEmpty(vulnerability.getAffects()));
            for (final Vulnerability.Affect affect : orEmpty(vulnerability.getAffects())) {
                final List<String> links = bomLinks.get(affect.getRef());
                if (links == null) {
                    throw new IllegalStateException(vulnerability.getId() + " in vex.json affects " + affect.getRef()
                            + ", which is not in vex.json or not part of a distribution anymore");
                }
                // Each affect is expressed as a BOM-Link into the matching SBOM. Trivy needs these links to
                // correlate the VEX with the SBOM it ships alongside. Note that Dependency-Track interprets a
                // BOM-Link that targets the whole project as affecting the project, so it may suppress the
                // finding against the unpatched upstream component; that is expected, the fix is backported.
                for (final String link : links) {
                    final Vulnerability.Affect linked = new Vulnerability.Affect();
                    linked.setRef(link);
                    affects.add(linked);
                }
            }
            vulnerability.setAffects(affects);
        }

        final Component tomee = new Component();
        tomee.setType(Component.Type.APPLICATION);
        tomee.setGroup("org.apache.tomee");
        tomee.setName("apache-tomee");
        tomee.setVersion(projectVersion);
        tomee.setPurl("pkg:maven/org.apache.tomee/apache-tomee@" + projectVersion);
        tomee.setBomRef(tomee.getPurl());

        vex.setMetadata(metadata(tomee));
        vex.setSerialNumber("urn:uuid:" + uuid(vexSource + bomLinks));
        save(vex, new File(target, "apache-tomee-" + projectVersion + "-vex.json"));
    }

    private Bom readVex(final File file) {
        try {
            final Matcher matcher = Pattern.compile("\\$\\{[^}]+}").matcher(java.nio.file.Files.readString(file.toPath()));
            vexSource = matcher.replaceAll(match -> Matcher.quoteReplacement(resolve(match.group())));
            return new JsonParser().parse(vexSource.getBytes(StandardCharsets.UTF_8));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } catch (final ParseException e) {
            throw new IllegalStateException("Cannot read " + file, e);
        }
    }

    private Metadata metadata(final Component component) {
        final Metadata metadata = new Metadata();
        metadata.setTimestamp(Date.from(Instant.parse(versions.getProperty("project.build.outputTimestamp"))));
        metadata.setComponent(component);
        metadata.setManufacturer(apache());
        metadata.setSupplier(apache());
        return metadata;
    }

    private static UUID uuid(final String content) {
        return UUID.nameUUIDFromBytes(content.getBytes(StandardCharsets.UTF_8));
    }

    // components, vulnerabilities and affects are optional in CycloneDX, so vex.json may omit them
    private static <T> List<T> orEmpty(final List<T> list) {
        return list == null ? List.of() : list;
    }

    private void save(final Bom bom, final File file) {
        try {
            final String json = BomGeneratorFactory.createJson(SPEC_VERSION, bom).toJsonString();
            final List<ParseException> errors = new JsonParser().validate(json, SPEC_VERSION);
            if (!errors.isEmpty()) {
                throw new IllegalStateException("Invalid document " + file.getName() + ": " + errors);
            }
            java.nio.file.Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } catch (final GeneratorException e) {
            throw new IllegalStateException("Cannot generate " + file.getName(), e);
        }
    }

    private Component toComponent(final File jar) {
        final Coordinates coordinates = coordinates(jar);
        final Model pom = pom(coordinates.groupId, coordinates.artifactId, coordinates.version);

        final Component component = new Component();
        component.setType(Component.Type.LIBRARY);
        component.setGroup(coordinates.groupId);
        component.setName(coordinates.name);
        component.setVersion(coordinates.version);
        component.setPurl(coordinates.purl());
        component.setBomRef(component.getPurl());
        component.setSupplier(supplier(pom, coordinates, jar));
        component.setLicenses(licenses(pom, coordinates, jar));
        try {
            component.setHashes(BomUtils.calculateHashes(jar, SPEC_VERSION,
                    List.of(Hash.Algorithm.SHA1, Hash.Algorithm.SHA_256, Hash.Algorithm.SHA_512)));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        return component;
    }

    private Coordinates coordinates(final File jar) {
        final String fileName = jar.getName();
        final String tomcat = versions.getProperty("tomcat.version");

        // jars which GenerateBoms leaves out
        if (fileName.equals("bootstrap.jar")) { // not in Maven Central on its own
            return new Coordinates("org.apache.tomcat", "tomcat", "bootstrap", tomcat, "?type=zip#bin/bootstrap.jar");
        }
        if (fileName.equals("catalina-ant.jar")) {
            return new Coordinates("org.apache.tomcat", "tomcat-catalina-ant", tomcat);
        }
        if (fileName.startsWith("tomcat-i18n-")) {
            return new Coordinates("org.apache.tomcat", fileName.replace(".jar", ""), tomcat);
        }
        if (fileName.startsWith("jakartaee-migration-")) {
            return withClassifier("org.apache.tomcat", "jakartaee-migration",
                    fileName.replaceAll("^jakartaee-migration-|(-shaded)?\\.jar$", ""), fileName);
        }

        final GenerateBoms.Artifact artifact = repository.from(jar);
        return withClassifier(artifact.getGroupId(), artifact.getArtifactId(), resolve(artifact.getVersion()), fileName);
    }

    private static Coordinates withClassifier(final String groupId, final String artifactId, final String version, final String fileName) {
        final String prefix = artifactId + "-" + version + "-";
        if (!fileName.startsWith(prefix)) {
            return new Coordinates(groupId, artifactId, version);
        }
        final String classifier = fileName.substring(prefix.length(), fileName.length() - ".jar".length());
        return new Coordinates(groupId, artifactId, artifactId, version, "?classifier=" + classifier + "&type=jar");
    }

    /**
     * GenerateBoms uses properties of the parent pom for some versions, e.g. ${tomcat.version}
     */
    private String resolve(final String version) {
        if (!version.startsWith("${")) {
            return version;
        }
        final String resolved = versions.getProperty(version.substring(2, version.length() - 1));
        if (resolved == null) {
            throw new IllegalStateException("Add " + version + " to sbom.properties");
        }
        return resolved;
    }

    private OrganizationalEntity supplier(final Model pom, final Coordinates coordinates, final File jar) {
        if (coordinates.isApache()) {
            return apache();
        }
        for (Model model = pom; model != null; model = parent(model)) {
            final Organization organization = model.getOrganization();
            if (organization != null && organization.getName() != null) {
                return organization(organization.getName().trim(), organization.getUrl());
            }
        }
        final String vendor = manifest(jar, "Bundle-Vendor", "Implementation-Vendor");
        return organization(vendor != null ? vendor : coordinates.groupId, null);
    }

    /**
     * If a pom has several licenses, the user can choose one of them:
     * https://maven.apache.org/pom.html#licenses
     */
    private LicenseChoice licenses(final Model pom, final Coordinates coordinates, final File jar) {
        final String known = LICENSES.get(coordinates.groupId + ":" + coordinates.artifactId);
        if (known != null) {
            return expression(known);
        }
        for (Model model = pom; model != null; model = parent(model)) {
            if (!model.getLicenses().isEmpty()) {
                return licenses(model.getLicenses());
            }
        }
        if (coordinates.isApache()) {
            return expression(APACHE_LICENSE);
        }
        final String bundleLicense = manifest(jar, "Bundle-License");
        if (bundleLicense == null) {
            return null;
        }
        final License license = new License();
        license.setName(bundleLicense);
        return licenses(List.of(license));
    }

    private static LicenseChoice licenses(final List<License> declared) {
        final List<String> ids = new ArrayList<>();
        final LicenseChoice named = new LicenseChoice();
        for (final License license : declared) {
            final String id = spdxId(license);
            if (id != null) {
                ids.add(id);
            }

            final org.cyclonedx.model.License item = new org.cyclonedx.model.License();
            if (id != null) {
                item.setId(id);
            } else {
                item.setName(license.getName() != null ? license.getName().trim() : license.getUrl());
            }
            if (license.getUrl() != null && BomUtils.validateUrlString(license.getUrl().trim())) {
                item.setUrl(license.getUrl().trim());
            }
            named.addLicense(item);
        }
        return ids.size() == declared.size()
                ? expression(ids.stream().distinct().collect(Collectors.joining(" OR ")))
                : named;
    }

    private static String spdxId(final License license) {
        for (final String text : new String[]{license.getName(), license.getUrl()}) {
            final LicenseChoice choice = text == null ? null : LicenseResolver.resolve(text.trim(), false);
            if (choice != null && choice.getLicenses() != null && choice.getLicenses().size() == 1
                    && choice.getLicenses().get(0).getId() != null) {
                return choice.getLicenses().get(0).getId();
            }
        }
        return null;
    }

    private static LicenseChoice expression(final String spdx) {
        final LicenseChoice choice = new LicenseChoice();
        choice.setExpression(new Expression(spdx));
        return choice;
    }

    private static OrganizationalEntity apache() {
        return organization("The Apache Software Foundation", "https://www.apache.org/");
    }

    private static OrganizationalEntity organization(final String name, final String url) {
        final OrganizationalEntity organization = new OrganizationalEntity();
        organization.setName(name);
        if (url != null && BomUtils.validateUrlString(url.trim())) {
            organization.setUrls(Collections.singletonList(url.trim()));
        }
        return organization;
    }

    private Model parent(final Model model) {
        final Parent parent = model.getParent();
        return parent == null ? null : pom(parent.getGroupId(), parent.getArtifactId(), parent.getVersion());
    }

    /**
     * @return null if the pom is not in the local repository, like the ones of jars which only come with the Tomcat zip
     */
    private Model pom(final String groupId, final String artifactId, final String version) {
        final File file = new File(localRepository, groupId.replace('.', '/') + "/" + artifactId + "/" + version
                + "/" + artifactId + "-" + version + ".pom");
        if (!file.isFile()) {
            return null;
        }
        try (final InputStream in = java.nio.file.Files.newInputStream(file.toPath())) {
            return new MavenXpp3Reader().read(in, false);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } catch (final XmlPullParserException e) {
            throw new IllegalStateException("Cannot read " + file, e);
        }
    }

    private static String manifest(final File jar, final String... names) {
        try (final JarFile file = new JarFile(jar)) {
            final Manifest manifest = file.getManifest();
            final Attributes attributes = manifest == null ? new Attributes() : manifest.getMainAttributes();
            for (final String name : names) {
                if (attributes.getValue(name) != null) {
                    return attributes.getValue(name).trim();
                }
            }
            return null;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class Coordinates {
        private final String groupId;
        private final String artifactId;
        private final String name;
        private final String version;
        private final String qualifiers;

        private Coordinates(final String groupId, final String artifactId, final String version) {
            this(groupId, artifactId, artifactId, version, "?type=jar");
        }

        private Coordinates(final String groupId, final String artifactId, final String name, final String version, final String qualifiers) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.name = name;
            this.version = version;
            this.qualifiers = qualifiers;
        }

        private boolean isApache() {
            return groupId.startsWith("org.apache.") || groupId.startsWith("commons-");
        }

        private String purl() {
            return "pkg:maven/" + groupId + "/" + artifactId + "@" + version + qualifiers;
        }
    }
}
