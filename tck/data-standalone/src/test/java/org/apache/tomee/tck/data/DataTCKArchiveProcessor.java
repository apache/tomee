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
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.tomee.tck.data;

import org.jboss.arquillian.container.test.spi.client.deployment.ApplicationArchiveProcessor;
import org.jboss.arquillian.test.spi.TestClass;
import org.jboss.shrinkwrap.api.Archive;
import org.jboss.shrinkwrap.api.ArchivePath;
import org.jboss.shrinkwrap.api.Node;
import org.jboss.shrinkwrap.api.asset.ArchiveAsset;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;

import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Arquillian ApplicationArchiveProcessor that adds a persistence.xml to
 * Jakarta Data TCK deployments. The TCK entities are JPA @Entity annotated,
 * but the TCK does not provide a persistence.xml since that is the
 * responsibility of the Jakarta Data implementation/runtime.
 *
 * This processor adds a persistence unit with auto-discovery (exclude-unlisted-classes=false)
 * so that all JPA entities in the deployment are automatically found.
 *
 * The JPA provider is selected based on the {@code jpa.provider} system property:
 * <ul>
 *   <li>{@code hibernate} — sets Hibernate as the explicit provider</li>
 *   <li>anything else or unset — no explicit provider (container default, typically OpenJPA)</li>
 * </ul>
 */
public class DataTCKArchiveProcessor implements ApplicationArchiveProcessor {

    private static String buildPersistenceXml(final Archive<?> archive) {
        final String provider = System.getProperty("jpa.provider", "");
        final String providerElement;
        if ("hibernate".equalsIgnoreCase(provider)) {
            providerElement =
                "        <provider>org.hibernate.jpa.HibernatePersistenceProvider</provider>\n";
        } else {
            providerElement = "";
        }

        // For Hibernate, list entity classes explicitly since exclude-unlisted-classes=false
        // doesn't reliably scan WAR classes with Hibernate in TomEE.
        final StringBuilder classElements = new StringBuilder();
        if ("hibernate".equalsIgnoreCase(provider)) {
            for (final String entityClass : findEntityClasses(archive)) {
                classElements.append("        <class>").append(entityClass).append("</class>\n");
            }
        }

        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<persistence xmlns=\"https://jakarta.ee/xml/ns/persistence\"\n" +
            "             xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n" +
            "             xsi:schemaLocation=\"https://jakarta.ee/xml/ns/persistence\n" +
            "               https://jakarta.ee/xml/ns/persistence/persistence_3_2.xsd\"\n" +
            "             version=\"3.2\">\n" +
            "    <persistence-unit name=\"tck-pu\" transaction-type=\"JTA\">\n" +
            providerElement +
            "        <jta-data-source>java:comp/DefaultDataSource</jta-data-source>\n" +
            classElements +
            "        <exclude-unlisted-classes>false</exclude-unlisted-classes>\n" +
            "        <properties>\n" +
            "            <!-- Standard JPA schema generation (works with all providers) -->\n" +
            "            <property name=\"jakarta.persistence.schema-generation.database.action\"\n" +
            "                      value=\"drop-and-create\"/>\n" +
            "            <!-- OpenJPA-specific schema generation -->\n" +
            "            <property name=\"openjpa.jdbc.SynchronizeMappings\"\n" +
            "                      value=\"buildSchema(ForeignKeys=true)\"/>\n" +
            "            <property name=\"openjpa.Log\" value=\"DefaultLevel=WARN\"/>\n" +
            "            <!-- EclipseLink-specific schema generation -->\n" +
            "            <property name=\"eclipselink.ddl-generation\"\n" +
            "                      value=\"drop-and-create-tables\"/>\n" +
            "            <property name=\"eclipselink.ddl-generation.output-mode\"\n" +
            "                      value=\"database\"/>\n" +
            "            <property name=\"eclipselink.logging.level\" value=\"WARNING\"/>\n" +
            "            <!-- Hibernate-specific schema generation -->\n" +
            "            <property name=\"hibernate.hbm2ddl.auto\" value=\"create-drop\"/>\n" +
            "        </properties>\n" +
            "    </persistence-unit>\n" +
            "</persistence>\n";
    }

    private static final String BEANS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<beans xmlns=\"https://jakarta.ee/xml/ns/jakartaee\"\n" +
        "       xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n" +
        "       xsi:schemaLocation=\"https://jakarta.ee/xml/ns/jakartaee\n" +
        "         https://jakarta.ee/xml/ns/jakartaee/beans_4_0.xsd\"\n" +
        "       version=\"4.0\"\n" +
        "       bean-discovery-mode=\"all\">\n" +
        "</beans>\n";

    /**
     * Scans the archive for .class files and returns the fully-qualified names of
     * classes annotated with @Entity. This is used to explicitly list entity classes
     * in persistence.xml for Hibernate, which doesn't reliably scan WAR classes.
     */
    private static List<String> findEntityClasses(final Archive<?> archive) {
        final List<String> entityClasses = new ArrayList<>();
        for (final Map.Entry<ArchivePath, Node> entry : archive.getContent().entrySet()) {
            final String path = entry.getKey().get();
            if (path.endsWith(".class") && path.startsWith("/WEB-INF/classes/")) {
                addIfEntity(path.substring("/WEB-INF/classes/".length()), entityClasses);
            } else if (path.startsWith("/WEB-INF/lib/") && entry.getValue().getAsset() instanceof ArchiveAsset) {
                // the TCK entities (e.g. NaturalNumber) come in a library jar
                final Archive<?> lib = ((ArchiveAsset) entry.getValue().getAsset()).getArchive();
                for (final ArchivePath libPath : lib.getContent().keySet()) {
                    if (libPath.get().endsWith(".class")) {
                        addIfEntity(libPath.get().substring(1), entityClasses);
                    }
                }
            }
        }
        // The TCK framework entities (e.g. NaturalNumber) reach the deployment through the TCK's
        // auxiliary archive, which Arquillian adds after this processor runs, so list them from the
        // TCK jar on the test classpath.
        for (final String classFile : frameworkClassFiles()) {
            addIfEntity(classFile, entityClasses);
        }
        return entityClasses;
    }

    private static List<String> frameworkClassFiles() {
        final String framework = "ee/jakarta/tck/data/framework/";
        final List<String> classFiles = new ArrayList<>();
        try {
            for (final URL url : Collections.list(Thread.currentThread().getContextClassLoader().getResources(framework))) {
                if ("jar".equals(url.getProtocol())) {
                    final JarURLConnection connection = (JarURLConnection) url.openConnection();
                    connection.setUseCaches(false); // closing a cached JarFile would close the class loader's copy
                    try (java.util.jar.JarFile jar = connection.getJarFile()) {
                        Collections.list(jar.entries()).stream()
                            .map(java.util.jar.JarEntry::getName)
                            .filter(name -> name.startsWith(framework) && name.endsWith(".class"))
                            .forEach(classFiles::add);
                    }
                }
            }
        } catch (final IOException e) {
            throw new IllegalStateException("Cannot list the Jakarta Data TCK framework classes", e);
        }
        return classFiles;
    }

    private static void addIfEntity(final String classFile, final List<String> entityClasses) {
        final String className = classFile.substring(0, classFile.length() - ".class".length()).replace('/', '.');
        try {
            final Class<?> clazz = Thread.currentThread().getContextClassLoader().loadClass(className);
            if (clazz.isAnnotationPresent(jakarta.persistence.Entity.class) && !entityClasses.contains(className)) {
                entityClasses.add(className);
            }
        } catch (final ClassNotFoundException | NoClassDefFoundError e) {
            // not loadable on the client side, not an entity we can list
        }
    }

    @Override
    public void process(final Archive<?> archive, final TestClass testClass) {
        if (archive instanceof WebArchive) {
            final WebArchive war = (WebArchive) archive;

            // The TCK deploys only a few classes of the test's package; add the whole package so
            // the repositories and entities the test methods use are there and the methods really
            // run inside the container (otherwise CDI cannot resolve them and JUnit reports passes)
            war.addPackage(testClass.getJavaClass().getPackage());

            // Add persistence.xml if not already present
            if (!archive.contains("WEB-INF/classes/META-INF/persistence.xml")) {
                war.addAsResource(new StringAsset(buildPersistenceXml(archive)), "META-INF/persistence.xml");
            }

            // Add beans.xml with bean-discovery-mode="all" so that @Repository
            // interfaces are scanned and ProcessAnnotatedType fires for them
            if (!archive.contains("WEB-INF/beans.xml")) {
                war.addAsWebInfResource(new StringAsset(BEANS_XML), "beans.xml");
            }
        }
    }
}
