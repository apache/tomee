/*
 *     Licensed to the Apache Software Foundation (ASF) under one or more
 *     contributor license agreements.  See the NOTICE file distributed with
 *     this work for additional information regarding copyright ownership.
 *     The ASF licenses this file to You under the Apache License, Version 2.0
 *     (the "License"); you may not use this file except in compliance with
 *     the License.  You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *     Unless required by applicable law or agreed to in writing, software
 *     distributed under the License is distributed on an "AS IS" BASIS,
 *     WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *     See the License for the specific language governing permissions and
 *     limitations under the License.
 */
package org.apache.openejb.arquillian.tests.jaxrs.context;

import jakarta.servlet.ServletConfig;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Context;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/**
 * {@code @Context ServletConfig} of an application whose servlet web.xml declares carries the declared servlet name
 * and init parameters, as in the Jakarta EE Platform TCK com.sun.ts.tests.jaxrs.platform.environment.servlet (TOMEE-4742).
 */
@RunWith(Arquillian.class)
public class ServletConfigWebXmlInjectionTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "ServletConfigWebXmlInjectionTest.war")
            .addClass(ServletConfigWebXmlInjectionTest.class)
            .addClasses(DeclaredApplication.class, DeclaredConfigResource.class)
            .setWebXML(new StringAsset("<web-app xmlns=\"https://jakarta.ee/xml/ns/jakartaee\" version=\"6.1\">\n"
                + "  <servlet>\n"
                + "    <servlet-name>DeclaredServlet</servlet-name>\n"
                + "    <init-param>\n"
                + "      <param-name>jakarta.ws.rs.Application</param-name>\n"
                + "      <param-value>" + DeclaredApplication.class.getName() + "</param-value>\n"
                + "    </init-param>\n"
                + "    <init-param>\n"
                + "      <param-name>custom</param-name>\n"
                + "      <param-value>value</param-value>\n"
                + "    </init-param>\n"
                + "  </servlet>\n"
                + "  <servlet-mapping>\n"
                + "    <servlet-name>DeclaredServlet</servlet-name>\n"
                + "    <url-pattern>/api/*</url-pattern>\n"
                + "  </servlet-mapping>\n"
                + "</web-app>\n"));
    }

    @Test
    public void declaredServletConfigIsInjected() {
        assertEquals("DeclaredServlet value",
            ClientBuilder.newClient().target(base.toExternalForm()).path("api/config").request().get(String.class));
    }

    public static class DeclaredApplication extends Application {
        @Override
        public Set<Class<?>> getClasses() {
            return Set.of(DeclaredConfigResource.class);
        }
    }

    @Path("config")
    public static class DeclaredConfigResource {
        @GET
        public String config(@Context final ServletConfig config) {
            return config.getServletName() + " " + config.getInitParameter("custom");
        }
    }
}
