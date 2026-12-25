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
package org.apache.openejb.config;

import jakarta.enterprise.inject.build.compatible.spi.BuildCompatibleExtension;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.apache.openejb.config.AnnotationDeployer.DiscoverAnnotatedBeans.declaresBuildCompatibleExtension;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BuildCompatibleExtensionArchiveTest {
    private static final String SERVICE = "META-INF/services/" + BuildCompatibleExtension.class.getName();

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void requiresAProviderInTheExplodedArchive() throws Exception {
        final File classes = temporaryFolder.newFolder("WEB-INF", "classes");
        final URL url = classes.toURI().toURL();
        assertFalse(declaresBuildCompatibleExtension(url));

        final Path service = classes.toPath().resolve(SERVICE);
        Files.createDirectories(service.getParent());
        Files.writeString(service, "  # comment\n  \n");
        assertFalse(declaresBuildCompatibleExtension(url));

        Files.writeString(service, "# providers\nexample.MyExtension # provider\n");
        assertTrue(declaresBuildCompatibleExtension(url));
    }

    @Test
    public void checksOnlyTheJarDeclaringTheProvider() throws Exception {
        final File jar = temporaryFolder.newFile("extension.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            out.putNextEntry(new JarEntry(SERVICE));
            out.write("example.MyExtension".getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(declaresBuildCompatibleExtension(jar.toURI().toURL()));
        assertFalse(declaresBuildCompatibleExtension(temporaryFolder.getRoot().toURI().toURL()));
    }
}
