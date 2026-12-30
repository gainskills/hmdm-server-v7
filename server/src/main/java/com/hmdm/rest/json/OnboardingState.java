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

package com.hmdm.rest.json;

import java.io.Serializable;
import java.util.Map;

/**
 * <p>A DTO telling the web console if the onboarding wizard should be opened after login.</p>
 */
public class OnboardingState implements Serializable {

    private static final long serialVersionUID = 4817203365910284471L;

    // The wizard should be opened
    private final boolean required;
    // Community edition: the kiosk mode is offered as a Premium feature
    private final boolean community;
    // Wizard options with the IDs of the configurations they set up; other options aren't offered
    private final Map<String, Integer> configurations;

    public OnboardingState(boolean required, boolean community, Map<String, Integer> configurations) {
        this.required = required;
        this.community = community;
        this.configurations = configurations;
    }

    public boolean isRequired() {
        return required;
    }

    public boolean isCommunity() {
        return community;
    }

    public Map<String, Integer> getConfigurations() {
        return configurations;
    }
}
