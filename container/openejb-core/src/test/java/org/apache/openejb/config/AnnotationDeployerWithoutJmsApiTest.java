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

import org.apache.openejb.jee.JndiConsumer;
import org.apache.openejb.jee.StatelessBean;
import org.apache.xbean.finder.AnnotationFinder;
import org.apache.xbean.finder.IAnnotationFinder;
import org.apache.xbean.finder.archive.ClassesArchive;
import org.junit.Test;

import jakarta.annotation.Resource;
import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The Web Profile distributions don't ship the (optional) Jakarta Messaging API,
 * annotation processing must not require it.
 */
public class AnnotationDeployerWithoutJmsApiTest {

    @Test
    public void buildAnnotatedRefsWithoutJmsApi() throws Exception {
        final URL containerClasses = AnnotationDeployer.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new NoJmsApiClassLoader(new URL[]{containerClasses}, getClass().getClassLoader())) {
            final Class<?> processAnnotatedBeans = loader.loadClass(AnnotationDeployer.ProcessAnnotatedBeans.class.getName());
            assertEquals(loader, processAnnotatedBeans.getClassLoader());

            final Object deployer = processAnnotatedBeans.getConstructor(boolean.class).newInstance(false);
            final Method buildAnnotatedRefs = processAnnotatedBeans.getMethod(
                "buildAnnotatedRefs", JndiConsumer.class, IAnnotationFinder.class, ClassLoader.class);

            final StatelessBean bean = new StatelessBean("Bean", Bean.class);
            final IAnnotationFinder finder = new AnnotationFinder(new ClassesArchive(Bean.class)).link();

            // used to fail with NoClassDefFoundError: jakarta/jms/JMSConnectionFactoryDefinitions
            buildAnnotatedRefs.invoke(deployer, bean, finder, getClass().getClassLoader());

            assertTrue(bean.getResourceRefMap().containsKey("java:comp/env/" + Bean.class.getName() + "/ds"));
        }
    }

    public static class Bean {
        @Resource
        private DataSource ds;
    }

    /**
     * Defines the {@code org.apache.openejb.config} classes itself and hides the Jakarta Messaging API from them.
     */
    private static final class NoJmsApiClassLoader extends URLClassLoader {

        private NoJmsApiClassLoader(final URL[] urls, final ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("jakarta.jms.")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith(AnnotationDeployer.class.getPackage().getName() + '.')) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                final Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try {
                    final Class<?> clazz = findClass(name);
                    if (resolve) {
                        resolveClass(clazz);
                    }
                    return clazz;
                } catch (final ClassNotFoundException notAContainerClass) { // test classes of the same package
                    return super.loadClass(name, resolve);
                }
            }
        }
    }
}
