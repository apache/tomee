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
package org.apache.tomee.microprofile.tck.opentelemetry;

import java.util.concurrent.Executor;

/**
 * The executor that JaxRsServerAsyncTest uses for its subtasks, see META-INF/microprofile-telemetry-tck.properties.
 * A new thread inherits the context class loader, the subtasks need it for CDI.
 */
public class TCKExecutor implements Executor {

    @Override
    public void execute(final Runnable command) {
        new Thread(command, "telemetry-tck-subtask").start();
    }
}
