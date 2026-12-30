/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2026 Headwind Solutions LLC (http://h-sms.com)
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

package com.hmdm.persistence.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;

/**
 * <p>A category grouping the platform-specific applications with the same purpose (Camera, Browser, etc.)</p>
 */
@Schema(description = "A category of applications with the same purpose")
@JsonIgnoreProperties(ignoreUnknown = true)
public class ApplicationCategory implements Serializable {

    private static final long serialVersionUID = 4127093385562019447L;

    @Schema(description = "A category ID")
    private Integer id;
    @Schema(description = "A category name used for translation: camera, browser, etc.")
    private String name;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Override
    public String toString() {
        return "ApplicationCategory{" +
                "id=" + id +
                ", name='" + name + '\'' +
                '}';
    }
}
