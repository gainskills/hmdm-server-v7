/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.guice;

import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.InputStreamList;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;

/**
 * Binary compatibility for platform-0.1.0 and separately compiled plugins.
 * New modules use the standard class loader accessor in AbstractLiquibaseModule.
 */
@Deprecated
public class LiquibaseJARResourceAccessor extends ClassLoaderResourceAccessor {
    @Override
    public InputStreamList openStreams(String relativeTo, String streamPath) throws IOException {
        if (streamPath == null || (!streamPath.startsWith("jar:file:") && !streamPath.startsWith("file:"))) {
            return super.openStreams(relativeTo, streamPath);
        }
        URL url = new URL(streamPath);
        URI resource;
        try {
            resource = url.toURI();
        } catch (Exception e) {
            resource = URI.create(streamPath.replace(" ", "%20"));
        }
        URLConnection connection = url.openConnection();
        connection.setUseCaches(false);
        return new InputStreamList(resource, connection.getInputStream());
    }
}
