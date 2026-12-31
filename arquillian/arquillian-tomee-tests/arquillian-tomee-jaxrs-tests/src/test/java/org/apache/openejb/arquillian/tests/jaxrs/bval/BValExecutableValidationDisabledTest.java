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

import jakarta.enterprise.context.RequestScoped;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.executable.ExecutableType;
import jakarta.validation.executable.ValidateOnExecution;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.WebTarget;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.OperateOnDeployment;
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
 * Turning off executable validation, for a type or in {@code validation.xml}, does not turn off the validation of
 * getter resource methods (Jakarta REST 4.0 section 7.4): they are validated with the resource.
 */
@RunWith(Arquillian.class)
public class BValExecutableValidationDisabledTest {
    @ArquillianResource
    @OperateOnDeployment("none")
    private URL none;

    @ArquillianResource
    @OperateOnDeployment("disabled")
    private URL disabled;

    @Deployment(name = "none", testable = false)
    public static WebArchive none() {
        return ShrinkWrap.create(WebArchive.class, "BValExecutableValidationNoneTest.war")
            .addClass(BValExecutableValidationDisabledTest.class) // includes both resources
            .addAsWebInfResource(new StringAsset("<beans bean-discovery-mode=\"annotated\" />"), "beans.xml");
    }

    @Deployment(name = "disabled", testable = false)
    public static WebArchive disabled() {
        return ShrinkWrap.create(WebArchive.class, "BValExecutableValidationDisabledTest.war")
            .addClass(BValExecutableValidationDisabledTest.class) // includes both resources
            .addAsResource(new StringAsset(
                "<validation-config xmlns=\"https://jakarta.ee/xml/ns/validation/configuration\" version=\"3.0\">"
                    + "<executable-validation enabled=\"false\" /></validation-config>"), "META-INF/validation.xml")
            .addAsWebInfResource(new StringAsset("<beans bean-discovery-mode=\"annotated\" />"), "beans.xml");
    }

    @Test
    public void validateOnExecutionNoneOfTypeKeepsGetterValidation() {
        assertOnlyGetterIsValidated(none, "none");
    }

    @Test
    public void executableValidationDisabledInValidationXmlKeepsGetterValidation() {
        assertOnlyGetterIsValidated(disabled, "default");
    }

    private static void assertOnlyGetterIsValidated(final URL base, final String resource) {
        final WebTarget target = ClientBuilder.newClient().target(base.toExternalForm()).path(resource);
        assertEquals(400, target.path("getter").queryParam("invalid", true).request().get().getStatus());
        assertEquals(200, target.path("getter").request().get().getStatus());
        // neither the parameter nor the return value is validated
        assertEquals(204, target.path("method").request().get().getStatus());
    }

    @Path("default")
    @RequestScoped
    public static class DefaultResource {
        @QueryParam("invalid")
        private boolean invalid;

        @GET
        @Path("getter")
        @NotNull
        public String getValue() {
            return invalid ? null : "ok";
        }

        @GET
        @Path("method")
        @NotNull
        public String echo(@QueryParam("value") @NotNull final String value) {
            return value;
        }
    }

    @Path("none")
    @RequestScoped
    @ValidateOnExecution(type = ExecutableType.NONE)
    public static class NoneResource {
        @QueryParam("invalid")
        private boolean invalid;

        @GET
        @Path("getter")
        @NotNull
        public String getValue() {
            return invalid ? null : "ok";
        }

        @GET
        @Path("method")
        @NotNull
        public String echo(@QueryParam("value") @NotNull final String value) {
            return value;
        }
    }
}
