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
package org.apache.openejb.server.cxf.rs;

import jakarta.validation.executable.ValidateOnExecution;
import org.junit.Test;

import java.util.Set;

import static jakarta.validation.executable.ExecutableType.ALL;
import static jakarta.validation.executable.ExecutableType.GETTER_METHODS;
import static jakarta.validation.executable.ExecutableType.NONE;
import static jakarta.validation.executable.ExecutableType.NON_GETTER_METHODS;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExecutableValidationPolicyTest {
    private final ExecutableValidationPolicy policy = new ExecutableValidationPolicy(true, Set.of(NON_GETTER_METHODS));

    @Test
    public void defaultsDistinguishGettersFromMethods() throws Exception {
        assertFalse(policy.isValidated(Resource.class.getMethod("getName")));
        assertFalse(policy.isDisabled(Resource.class.getMethod("getName")));
        assertFalse(policy.isValidated(Resource.class.getMethod("isReady")));
        assertTrue(policy.isValidated(Resource.class.getMethod("getName", String.class)));
        assertTrue(policy.isValidated(Resource.class.getMethod("getNothing")));
        assertTrue(policy.isValidated(Resource.class.getMethod("isBoxed")));
    }

    @Test
    public void methodOverridesTypeAndInheritsFromContract() throws Exception {
        assertTrue(policy.isValidated(Implementation.class.getMethod("getEnabled")));
        assertFalse(policy.isValidated(Implementation.class.getMethod("getDisabled")));
        assertTrue(policy.isDisabled(Implementation.class.getMethod("getDisabled")));
        assertTrue(policy.isValidated(Implementation.class.getMethod("getOther")));
    }

    @Test
    public void implicitOnTypeUsesConfiguredDefaults() throws Exception {
        final var getters = new ExecutableValidationPolicy(true, Set.of(GETTER_METHODS));
        assertTrue(getters.isValidated(Resource.class.getMethod("getName")));
        assertTrue(getters.isDisabled(Resource.class.getMethod("getName", String.class)));
        assertTrue(policy.isDisabled(Implementation.class.getMethod("save", String.class)));
    }

    @Test
    public void globalSwitchDisablesAutomaticValidationEvenWithExplicitOptIn() throws Exception {
        final var disabled = new ExecutableValidationPolicy(false, Set.of(GETTER_METHODS));
        assertFalse(disabled.isValidated(Implementation.class.getMethod("getEnabled")));
        assertTrue(disabled.isDisabled(Implementation.class.getMethod("getOther")));
    }

    @ValidateOnExecution
    interface Resource {
        String getName();
        String getName(String id);
        void getNothing();
        boolean isReady();
        Boolean isBoxed();
    }

    @ValidateOnExecution(type = NONE)
    interface Contract<T> {
        void save(T item);

        @ValidateOnExecution
        String getEnabled();

        String getDisabled();
    }

    @ValidateOnExecution(type = ALL)
    abstract static class Implementation implements Contract<String> {
        @Override
        public abstract void save(String item);

        @Override
        public abstract String getEnabled();

        @Override
        public abstract String getDisabled();

        public abstract String getOther();
    }
}
