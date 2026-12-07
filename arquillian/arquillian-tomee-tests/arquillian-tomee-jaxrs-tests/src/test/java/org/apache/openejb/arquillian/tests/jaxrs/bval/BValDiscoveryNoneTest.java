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
package org.apache.openejb.arquillian.tests.jaxrs.bval;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.MediaType;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;

import static org.junit.Assert.assertEquals;

/**
 * The webapp uses CDI but its resources are not CDI beans, so no CDI interceptor validates them and the JAX-RS
 * validation has to, as in the Jakarta EE Platform TCK com.sun.ts.tests.jaxrs.platform.beanvalidation (TOMEE-4742).
 */
@RunWith(Arquillian.class)
public class BValDiscoveryNoneTest {
    @ArquillianResource
    private URL base;

    @Deployment(testable = false)
    public static WebArchive war() {
        return ShrinkWrap.create(WebArchive.class, "BValDiscoveryNoneTest.war")
            .addClasses(ValidatedResource.class, ValidatedPropertyResource.class)
            .addAsWebInfResource(new StringAsset("<beans bean-discovery-mode=\"none\" />"), "beans.xml");
    }

    @Test
    public void validParameter() {
        assertEquals("ok", target().path("validated/param").request()
            .post(Entity.entity("ok", MediaType.TEXT_PLAIN_TYPE), String.class));
    }

    @Test
    public void invalidParameterIsBadRequest() {
        assertEquals(400, target().path("validated/param").request()
            .post(Entity.entity("too long", MediaType.TEXT_PLAIN_TYPE)).getStatus());
    }

    @Test
    public void invalidReturnValueIsInternalServerError() {
        assertEquals(500, target().path("validated/return").request()
            .post(Entity.entity("too long", MediaType.TEXT_PLAIN_TYPE)).getStatus());
    }

    @Test
    public void invalidResourcePropertyIsBadRequest() {
        assertEquals(400, target().path("property").request().get().getStatus());
    }

    private WebTarget target() {
        return ClientBuilder.newClient().target(base.toExternalForm());
    }

    @Path("validated")
    public static class ValidatedResource {
        @POST
        @Path("param")
        public String param(@Size(max = 3) final String value) {
            return value;
        }

        @POST
        @Path("return")
        @Size(max = 3)
        public String returned(final String value) {
            return value;
        }
    }

    @Path("property")
    public static class ValidatedPropertyResource {
        @NotNull
        public String getMissing() {
            return null;
        }

        @GET
        public String get() {
            return "the resource instance is invalid";
        }
    }
}
