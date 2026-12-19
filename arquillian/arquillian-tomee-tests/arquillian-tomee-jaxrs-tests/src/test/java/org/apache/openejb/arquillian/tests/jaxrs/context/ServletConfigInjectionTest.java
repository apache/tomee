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
import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Context;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/**
 * {@code @Context ServletConfig} of a resource served by TomEE's JAX-RS filter, as in the Jakarta EE Platform TCK
 * com.sun.ts.tests.jaxrs.platform.environment.servlet (TOMEE-4742).
 */
@RunWith(Arquillian.class)
public class ServletConfigInjectionTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "ServletConfigInjectionTest.war")
            .addClass(ServletConfigInjectionTest.class)
            .addClasses(ServletConfigApplication.class, ServletConfigResource.class);
    }

    @Test
    public void servletConfigIsInjected() {
        assertEquals(ServletConfigApplication.class.getName() + " /ServletConfigInjectionTest",
            ClientBuilder.newClient().target(base.toExternalForm()).path("api/config").request().get(String.class));
    }

    @ApplicationPath("api")
    public static class ServletConfigApplication extends Application {
        @Override
        public Set<Class<?>> getClasses() {
            return Set.of(ServletConfigResource.class);
        }
    }

    @Path("config")
    public static class ServletConfigResource {
        @GET
        public String config(@Context final ServletConfig config) {
            return config.getServletName() + " " + config.getServletContext().getContextPath();
        }
    }
}
