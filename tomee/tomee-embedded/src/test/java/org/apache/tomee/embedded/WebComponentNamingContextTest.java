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
package org.apache.tomee.embedded;

import org.apache.openejb.loader.Files;
import org.apache.openejb.util.NetworkUtil;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;

import jakarta.ejb.EJB;
import jakarta.ejb.Stateless;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import javax.naming.InitialContext;
import javax.naming.NameClassPair;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;

/**
 * The references a web module declares outside of java:comp/env - its java:module/env and java:app/env
 * entries, or the built-in java:comp/ComponentName and java:module/ModuleName - are bound in their own
 * namespace only. They do not show up again below java:comp/env, which is the same context as
 * java:module/env in a web module (EE.5.2.2), so listing it returns what an enterprise bean of the module
 * lists (TOMEE-4658).
 */
public class WebComponentNamingContextTest {
    /**
     * The environment naming contexts list the entries bound below them, as an enterprise bean of the
     * same module sees them: name and sub, without comp and module entries next to them.
     */
    @Test
    public void listEnvironmentNamingContexts() throws Exception {
        try (final Container container = deploy()) {
            final HttpClient client = HttpClient.newHttpClient();
            assertEquals("[name, sub]", get(client, container, "list", "java:module/env"));
            assertEquals("[name, sub]", get(client, container, "list", "java:comp/env"));
            assertEquals("[name, sub]", get(client, container, "list", "java:app/env"));
            assertEquals("[NamedBean, name]", get(client, container, "list", "java:module/env/sub"));
        }
    }

    /**
     * The entries declared outside of java:comp/env are still bound in their own namespace.
     */
    @Test
    public void lookupEntriesOutsideOfCompEnv() throws Exception {
        try (final Container container = deploy()) {
            final HttpClient client = HttpClient.newHttpClient();
            assertEquals("module", get(client, container, "lookup", "java:module/env/name"));
            assertEquals("module", get(client, container, "lookup", "java:comp/env/name"));
            assertEquals("module", get(client, container, "lookup", "java:module/env/sub/name"));
            assertEquals("wide", get(client, container, "lookup", "java:app/env/name"));
            assertEquals("wide", get(client, container, "lookup", "java:app/env/sub/name"));
            assertEquals("naming", get(client, container, "lookup", "java:module/ModuleName"));
            assertEquals("named", get(client, container, "lookup", "java:comp/env/sub/NamedBean"));
            assertEquals("true", get(client, container, "lookup", "java:comp/BeanManager"));
            assertEquals("true", get(client, container, "lookup", "java:comp/TransactionSynchronizationRegistry"));
        }
    }

    private Container deploy() throws Exception {
        final String ejbJar = "<ejb-jar xmlns=\"https://jakarta.ee/xml/ns/jakartaee\" version=\"4.0\">\n"
                + "  <enterprise-beans>\n"
                + "    <session>\n"
                + "      <ejb-name>NamedBean</ejb-name>\n"
                + entry("java:module/env/name", "module")
                + entry("java:app/env/name", "wide")
                + entry("java:module/env/sub/name", "module")
                + entry("java:app/env/sub/name", "wide")
                + "    </session>\n"
                + "  </enterprise-beans>\n"
                + "</ejb-jar>\n";
        final File war = new File(Files.mkdirs(new File("target/" + WebComponentNamingContextTest.class.getSimpleName())), "naming.war");
        ShrinkWrap.create(WebArchive.class, war.getName())
                .addClasses(NamedBean.class, NamingServlet.class)
                .addAsWebInfResource(new StringAsset(ejbJar), "ejb-jar.xml")
                .as(ZipExporter.class)
                .exportTo(war, true);

        final Container container = new Container(new Configuration().http(NetworkUtil.getNextAvailablePort()));
        try {
            container.deploy("naming", war);
        } catch (final Exception e) {
            container.close();
            throw e;
        }
        return container;
    }

    private String entry(final String name, final String value) {
        return "      <env-entry>\n"
                + "        <env-entry-name>" + name + "</env-entry-name>\n"
                + "        <env-entry-type>java.lang.String</env-entry-type>\n"
                + "        <env-entry-value>" + value + "</env-entry-value>\n"
                + "      </env-entry>\n";
    }

    private String get(final HttpClient client, final Container container, final String action, final String name) throws Exception {
        final URI uri = URI.create("http://localhost:" + container.getConfiguration().getHttpPort() + "/naming/naming?" + action + "=" + name);
        return client.send(HttpRequest.newBuilder(uri).build(), BodyHandlers.ofString()).body();
    }

    @Stateless
    public static class NamedBean {
        public String name() {
            return "named";
        }
    }

    @WebServlet(urlPatterns = "/naming")
    public static class NamingServlet extends HttpServlet {
        // java:comp/env/sub/NamedBean, so java:module/env/sub is shared with the env entries above
        @EJB(beanName = "NamedBean", name = "sub/NamedBean")
        private NamedBean bean;

        @Override
        protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
            try {
                final String lookup = request.getParameter("lookup");
                if (lookup != null) {
                    final Object value = InitialContext.doLookup(lookup);
                    response.getWriter().print(describe(value));
                    return;
                }

                final Set<String> names = new TreeSet<>();
                final NamingEnumeration<NameClassPair> list = InitialContext.<javax.naming.Context>doLookup(request.getParameter("list")).list("");
                while (list.hasMore()) {
                    names.add(list.next().getName());
                }
                response.getWriter().print(names);
            } catch (final NamingException e) {
                response.getWriter().print(e);
            }
        }

        // the value of a string or a bean, whether there is one otherwise
        private String describe(final Object value) {
            if (value instanceof String string) {
                return string;
            }
            if (value instanceof NamedBean namedBean) {
                return namedBean.name();
            }
            return String.valueOf(value != null);
        }
    }
}
