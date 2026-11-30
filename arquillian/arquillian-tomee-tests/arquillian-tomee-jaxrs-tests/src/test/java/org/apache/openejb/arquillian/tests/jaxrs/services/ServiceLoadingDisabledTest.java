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
package org.apache.openejb.arquillian.tests.jaxrs.services;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Feature;
import jakarta.ws.rs.core.FeatureContext;
import jakarta.ws.rs.core.Response;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;
import java.util.Map;
import java.util.Set;

import static java.util.Collections.singleton;
import static java.util.Collections.singletonMap;
import static org.junit.Assert.assertEquals;

/**
 * jakarta.ws.rs.loadServices set to false by the application disables the META-INF/services lookup.
 *
 * @see <a href="https://issues.apache.org/jira/browse/TOMEE-4643">TOMEE-4643</a>
 */
@RunWith(Arquillian.class)
public class ServiceLoadingDisabledTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "ServiceLoadingDisabledTest.war")
            .addClass(ServiceLoadingDisabledTest.class)
            .addAsResource(new StringAsset(ServiceFeature.class.getName() + "\n"),
                "META-INF/services/" + Feature.class.getName());
    }

    @Test
    public void featureFromServicesIsIgnored() {
        final Client client = ClientBuilder.newClient();
        try {
            assertEquals("endpoint", client.target(base.toExternalForm() + "ServiceLoadingDisabledTest-App")
                    .path("test")
                    .request().get(String.class));
        } finally {
            client.close();
        }
    }

    @Path("test")
    public static class Endpoint {
        @GET
        public String get() {
            return "endpoint";
        }
    }

    public static class ServiceFeature implements Feature {
        @Override
        public boolean configure(final FeatureContext context) {
            context.register((ContainerRequestFilter) ctx -> ctx.abortWith(Response.ok("service-loaded").build()));
            return true;
        }
    }

    @ApplicationPath("ServiceLoadingDisabledTest-App")
    public static class App extends Application {
        @Override
        public Set<Class<?>> getClasses() {
            return singleton(Endpoint.class);
        }

        @Override
        public Map<String, Object> getProperties() {
            return singletonMap("jakarta.ws.rs.loadServices", "false");
        }
    }
}
