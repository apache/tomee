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
package org.apache.openejb.threads.task;

import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.ri.sp.PseudoSecurityService;
import org.apache.openejb.spi.SecurityService;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;

public class CUTaskContainerListenerTest {
    @BeforeClass
    public static void forceSecurityService() {
        SystemInstance.get().setComponent(SecurityService.class, new PseudoSecurityService());
    }

    @AfterClass
    public static void reset() {
        SystemInstance.reset();
    }

    @Test
    public void taskCreatedBeforeListenerRegistrationKeepsRunning() {
        final AtomicInteger runs = new AtomicInteger();
        final CURunnable createdWithoutListeners = new CURunnable(runs::incrementAndGet);

        final List<String> events = new ArrayList<>();
        CUTask.addContainerListener(new RecordingListener("first", events));
        final CURunnable createdWithOneListener = new CURunnable(runs::incrementAndGet);
        CUTask.addContainerListener(new RecordingListener("second", events));

        createdWithoutListeners.run();
        createdWithoutListeners.run();
        createdWithOneListener.run();

        assertEquals(3, runs.get());
        assertEquals(asList("first:start", "first:end"), events);
    }

    private static class RecordingListener implements CUTask.ContainerListener<String> {
        private final String name;
        private final transient List<String> events;

        private RecordingListener(final String name, final List<String> events) {
            this.name = name;
            this.events = events;
        }

        @Override
        public String onCreation() {
            return name;
        }

        @Override
        public String onStart(final String state) {
            events.add(state + ":start");
            return state;
        }

        @Override
        public void onEnd(final String oldState) {
            events.add(oldState + ":end");
        }
    }
}
