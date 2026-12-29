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
package org.apache.openejb.arquillian.common;

import org.junit.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NextPortTest {

    @Test
    public void portsOfTheRange() {
        final Set<Integer> ports = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            final int port = TomEEContainer.nextPort(33001, 36000, List.of());
            assertTrue("" + port, port >= 33001 && port <= 36000);
            ports.add(port);
        }
        assertTrue("always the same port: " + ports, ports.size() > 1);
    }

    @Test
    public void wholeRangeIsSearched() throws IOException {
        final int free = freePorts();
        // whatever the start is, only the first port is left
        for (int i = 0; i < 50; i++) {
            assertEquals(free, TomEEContainer.nextPort(free, free + 2, List.of(free + 1, free + 2)));
        }
    }

    @Test
    public void usedPortIsSkipped() throws IOException {
        final int free = freePorts();
        try (ServerSocket used = new ServerSocket(free)) {
            for (int i = 0; i < 50; i++) {
                assertEquals(free + 1, TomEEContainer.nextPort(used.getLocalPort(), free + 1, List.of()));
            }
        }
    }

    @Test
    public void noPortLeft() throws IOException {
        try (ServerSocket used = new ServerSocket(0)) {
            assertEquals(-1, TomEEContainer.nextPort(used.getLocalPort(), used.getLocalPort(), List.of()));
        }
    }

    /**
     * @return the first one of three free ports in a row
     */
    private static int freePorts() {
        final Collection<Integer> none = List.of();
        for (int i = 0; i < 100; i++) {
            final int port = TomEEContainer.nextPort(33001, 35998, none);
            if (isFree(port + 1) && isFree(port + 2)) {
                return port;
            }
        }
        throw new IllegalStateException("no free ports");
    }

    private static boolean isFree(final int port) {
        try (ServerSocket socket = new ServerSocket(port)) {
            return socket.getLocalPort() == port;
        } catch (final IOException e) {
            return false;
        }
    }
}
