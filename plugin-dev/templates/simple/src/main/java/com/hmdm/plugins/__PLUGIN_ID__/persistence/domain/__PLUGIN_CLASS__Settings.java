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

package com.hmdm.plugins.__PLUGIN_ID__.persistence.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.hmdm.persistence.domain.CustomerData;
import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;

/**
 * <p>A domain object representing a single collection of <code>__PLUGIN_CLASS__</code> plugin settings per customer account.</p>
 *
 * <p>This is a stub. Add the plugin-specific settings here.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true, value = {"customerId"})
public class __PLUGIN_CLASS__Settings implements CustomerData, Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * <p>An ID of a setting record.</p>
     */
    @Schema(description = "An ID of a setting record.")
    private Integer id;

    /**
     * <p>An ID of a customer account which the record belongs to.</p>
     */
    @Schema(hidden = true)
    private int customerId;

    /**
     * <p>Constructs new <code>__PLUGIN_CLASS__Settings</code> instance. This implementation does nothing.</p>
     */
    public __PLUGIN_CLASS__Settings() {
    }

    @Override
    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    @Override
    public int getCustomerId() {
        return customerId;
    }

    @Override
    public void setCustomerId(int customerId) {
        this.customerId = customerId;
    }

    @Override
    public String toString() {
        return "__PLUGIN_CLASS__Settings{" +
                "id=" + id +
                ", customerId=" + customerId +
                '}';
    }
}
