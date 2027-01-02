package com.hmdm.plugins.push.persistence.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import com.hmdm.persistence.domain.CustomerData;

@JsonIgnoreProperties(ignoreUnknown = true, value = {"customerId", "id", "common"})
public class PushRetentionSettings implements CustomerData {
    private int customerId;
    private boolean autoCleanup;
    private Integer retentionDays;

    @Override public Integer getId() { return customerId; }
    @Override public int getCustomerId() { return customerId; }
    @Override public void setCustomerId(int customerId) { this.customerId = customerId; }
    public boolean isAutoCleanup() { return autoCleanup; }
    public void setAutoCleanup(boolean autoCleanup) { this.autoCleanup = autoCleanup; }
    @JsonSetter("retentionDays")
    private void readRetentionDays(JsonNode days) {
        if (days == null || days.isNull()) {
            retentionDays = null;
        } else if (days.isIntegralNumber() && days.canConvertToInt()) {
            retentionDays = days.intValue();
        } else {
            throw new IllegalArgumentException("Retention days must be an integer");
        }
    }

    public Integer getRetentionDays() { return retentionDays; }
    public void setRetentionDays(Integer retentionDays) { this.retentionDays = retentionDays; }
}
