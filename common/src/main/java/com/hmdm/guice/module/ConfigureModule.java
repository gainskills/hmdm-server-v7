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

package com.hmdm.guice.module;

import com.google.inject.AbstractModule;
import com.google.inject.name.Names;
import com.hmdm.auth.IHmdmAuth;
import com.hmdm.auth.LocalAuth;
import com.hmdm.persistence.domain.Application;

import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.session.NativeSessionProvider;
import com.hmdm.util.StringUtil;
import jakarta.servlet.ServletContext;

public class ConfigureModule extends AbstractModule {
    private final String baseDirectoryParameter = "base.directory";
    private final String filesDirectoryParameter = "files.directory";
    private final String baseUrlParameter = "base.url";
    private final String pluginFilesDirectoryParameter = "plugins.files.directory";
    private final String usageScenarioParameter = "usage.scenario";
    private final String secureEnrollmentParameter = "secure.enrollment";
    private final String hashSecretParameter = "hash.secret";
    private final String hstsParameter = "strict.transport.security";
    private final String preventDuplicateParameter = "prevent.duplicate.enrollment";
    private final String transmitPasswordParameter = "transmit.password";
    private final String authClassParameter = "auth.class";
    private final String sessionClassParameter = "session.class";
    private final String aaptCommandParameter = "aapt.command";
    private final String roleOrgadminIdParameter = "role.orgadmin.id";
    private final String launcherPackageParameter = "launcher.package";
    private final String rebrandingNameParameter = "rebranding.name";
    private final String rebrandingVendorParameter = "rebranding.vendor.name";
    private final String rebrandingVendorLinkParameter = "rebranding.vendor.link";
    private final String rebrandingLogoParameter = "rebranding.logo";
    private final String rebrandingMobileNameParameter = "rebranding.mobile.name";
    private final String rebrandingSignupLinkParameter = "rebranding.signup.link";
    private final String rebrandingTermsLinkParameter = "rebranding.terms.link";
    private final String legacyUrlLinkParameter = "legacy.url.link";
    private final String smtpHostParameter = "smtp.host";
    private final String smtpPortParameter = "smtp.port";
    private final String smtpSslParameter = "smtp.ssl";
    private final String smtpStartTlsParameter = "smtp.starttls";
    private final String smtpSslProtocolsParameter = "smtp.ssl.protocols";
    private final String smtpSslTrustParameter = "smtp.ssl.trust";
    private final String smtpUsernameParameter = "smtp.username";
    private final String smtpPasswordParameter = "smtp.password";
    private final String smtpFromParameter = "smtp.from";
    private final String deviceFastSearchCharsParameter = "device.fast.search.chars";
    private final String sqlInitScriptPath = "sql.init.script.path";
    private final String proxyAddresses = "proxy.addresses";
    private final String proxyIpHeader = "proxy.ip.header";
    private final String customerAutoStatus = "customer.auto.status";
    private final String adminEmail = "admin.email";
    private final String mailchimpUrl = "mailchimp.url";
    private final String mailchimpKey = "mailchimp.key";
    private final String customerSignup = "customer.signup";
    private final String customerSignupCopySettings = "customer.signup.copy.settings";
    private final String customerSignupConfigurations = "customer.signup.configurations";
    private final String customerSignupSupportEmail = "customer.signup.support.email";
    private final String customerSignupDeviceLimit = "customer.signup.device.limit";
    private final String customerSignupSizeLimit = "customer.signup.size.limit";
    private final String customerSignupExpiryDays = "customer.signup.expiry.days";
    private final String customerSignupDeviceConfig = "customer.signup.device.config";
    private final String emailRecoverySubj = "email.recovery.subj";
    private final String emailRecoveryBody = "email.recovery.body";
    private final String emailSignupSubj = "email.signup.subj";
    private final String emailSignupBody = "email.signup.body";
    private final String emailSignupCompleteSubj = "email.signup.complete.subj";
    private final String emailSignupCompleteBody = "email.signup.complete.body";
    private final String ldapAdminBind = "ldap.admin.bind";
    private final String ldapHost = "ldap.host";
    private final String ldapPort = "ldap.port";
    private final String ldapBaseDn = "ldap.base.dn";
    private final String ldapAdminDn = "ldap.admin.dn";
    private final String ldapAdminPassword = "ldap.admin.password";
    private final String ldapUsernameAttribute = "ldap.username.attribute";
    private final String ldapUserDn = "ldap.user.dn";
    private final String ldapDefaultRole = "ldap.default.role";
    private final String ldapCustomerId = "ldap.customer.id";
    private final String deviceAllowedAddress = "device.allowed.address";
    private final String uiAllowedAddress = "ui.allowed.address";
    private final String apkTrustedUrlParameter = "apk.trusted.url";
    private final String jwtSecretKey = "jwt.secretkey";
    private final String jwtValidity = "jwt.validity";
    private final String jwtValidityForRememberMe = "jwt.validityrememberme";
    private final String twoFactorEncryptionKey = "twofactor.encryption.key";
    private final String internalUrl = "internal.url";
    private final String internalSourceIp = "internal.source.ip";
    private final ServletContext context;

    public ConfigureModule(ServletContext context) {
        this.context = context;
    }

    private String resolveStr(String name, String fallback) {
        return StringUtil.resolveParameter(this.context.getInitParameter(name), fallback);
    }

    private boolean resolveBool(String name, boolean fallback) {
        String val = StringUtil.resolveParameter(this.context.getInitParameter(name), fallback ? "true" : "false");
        return "1".equals(val) || Boolean.parseBoolean(val);
    }

    private int resolveInt(String name, int fallback) {
        String val = StringUtil.resolveParameter(this.context.getInitParameter(name), "");
        if (val.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    protected void configure() {
        this.bindConstant().annotatedWith(Names.named(filesDirectoryParameter)).to(resolveStr(filesDirectoryParameter, ""));
        this.bindConstant().annotatedWith(Names.named(baseUrlParameter)).to(resolveStr(baseUrlParameter, ""));
        this.bindConstant().annotatedWith(Names.named("cors.allowed.origins")).to(
                java.util.Objects.toString(context.getInitParameter("cors.allowed.origins"), ""));
        this.bindConstant().annotatedWith(Names.named(pluginFilesDirectoryParameter)).to(resolveStr(pluginFilesDirectoryParameter, ""));
        this.bindConstant().annotatedWith(Names.named(usageScenarioParameter)).to(resolveStr(usageScenarioParameter, ""));
        this.bindConstant().annotatedWith(Names.named("send.stats")).to(resolveBool("send.stats", true));
        this.bindConstant().annotatedWith(Names.named(secureEnrollmentParameter)).to(resolveBool(secureEnrollmentParameter, false));
        this.bindConstant().annotatedWith(Names.named(hashSecretParameter)).to(resolveStr(hashSecretParameter, ""));
        this.bindConstant().annotatedWith(Names.named(hstsParameter)).to(resolveBool(hstsParameter, false));
        this.bindConstant().annotatedWith(Names.named(preventDuplicateParameter)).to(resolveBool(preventDuplicateParameter, false));
        this.bindConstant().annotatedWith(Names.named(aaptCommandParameter)).to(resolveStr(aaptCommandParameter, ""));
        this.bindConstant().annotatedWith(Names.named(roleOrgadminIdParameter)).to(resolveInt(roleOrgadminIdParameter, 2));
        this.bindConstant().annotatedWith(Names.named(launcherPackageParameter)).to(
                resolveStr(launcherPackageParameter, Application.DEFAULT_LAUNCHER_PACKAGE));

        // Optional parameters (Guice doesn't allow to bind string to null)
        this.bindConstant().annotatedWith(Names.named(baseDirectoryParameter)).to(resolveStr(baseDirectoryParameter, ""));
        this.bindConstant().annotatedWith(Names.named(transmitPasswordParameter)).to(resolveBool(transmitPasswordParameter, false));
        String opt = resolveStr(authClassParameter, "");
        try {
            Class authImpl = !opt.isEmpty() ? Class.forName("com.hmdm.auth." + opt + "Auth") : LocalAuth.class;
            this.bind(IHmdmAuth.class).annotatedWith(Names.named(authClassParameter))
                    .to(authImpl);
        } catch (Exception e) {
            this.bind(IHmdmAuth.class).annotatedWith(Names.named(authClassParameter))
                    .to(LocalAuth.class);
        }
        opt = resolveStr(sessionClassParameter, "");
        try {
            Class sessionProviderImpl = !opt.isEmpty() ? Class.forName("com.hmdm.session." + opt + "SessionProvider") :
                    NativeSessionProvider.class;
            this.bind(IHmdmSessionProvider.class).annotatedWith(Names.named(sessionClassParameter))
                    .to(sessionProviderImpl);
        } catch (Exception e) {
            this.bind(IHmdmSessionProvider.class).annotatedWith(Names.named(sessionClassParameter))
                    .to(NativeSessionProvider.class);
        }
        // Rebranding
        this.bindConstant().annotatedWith(Names.named(rebrandingNameParameter)).to(resolveStr(rebrandingNameParameter, ""));
        this.bindConstant().annotatedWith(Names.named(rebrandingVendorParameter)).to(resolveStr(rebrandingVendorParameter, ""));
        this.bindConstant().annotatedWith(Names.named(rebrandingVendorLinkParameter)).to(resolveStr(rebrandingVendorLinkParameter, ""));
        this.bindConstant().annotatedWith(Names.named(rebrandingLogoParameter)).to(resolveStr(rebrandingLogoParameter, ""));
        this.bindConstant().annotatedWith(Names.named(rebrandingMobileNameParameter)).to(resolveStr(rebrandingMobileNameParameter, ""));
        this.bindConstant().annotatedWith(Names.named(rebrandingSignupLinkParameter)).to(resolveStr(rebrandingSignupLinkParameter, ""));
        this.bindConstant().annotatedWith(Names.named(rebrandingTermsLinkParameter)).to(resolveStr(rebrandingTermsLinkParameter, ""));
        this.bindConstant().annotatedWith(Names.named(legacyUrlLinkParameter)).to(resolveStr(legacyUrlLinkParameter, ""));

        // SMTP
        this.bindConstant().annotatedWith(Names.named(smtpHostParameter)).to(resolveStr(smtpHostParameter, ""));
        this.bindConstant().annotatedWith(Names.named(smtpPortParameter)).to(resolveInt(smtpPortParameter, 25));
        this.bindConstant().annotatedWith(Names.named(smtpSslParameter)).to(resolveBool(smtpSslParameter, false));
        this.bindConstant().annotatedWith(Names.named(smtpStartTlsParameter)).to(resolveBool(smtpStartTlsParameter, false));
        this.bindConstant().annotatedWith(Names.named(smtpSslProtocolsParameter)).to(resolveStr(smtpSslProtocolsParameter, ""));
        this.bindConstant().annotatedWith(Names.named(smtpSslTrustParameter)).to(resolveStr(smtpSslTrustParameter, ""));
        this.bindConstant().annotatedWith(Names.named(smtpUsernameParameter)).to(resolveStr(smtpUsernameParameter, ""));
        this.bindConstant().annotatedWith(Names.named(smtpPasswordParameter)).to(resolveStr(smtpPasswordParameter, ""));
        this.bindConstant().annotatedWith(Names.named(smtpFromParameter)).to(resolveStr(smtpFromParameter, ""));

        // Other
        this.bindConstant().annotatedWith(Names.named(deviceFastSearchCharsParameter)).to(resolveInt(deviceFastSearchCharsParameter, 5));
        this.bindConstant().annotatedWith(Names.named(sqlInitScriptPath)).to(resolveStr(sqlInitScriptPath, ""));
        this.bindConstant().annotatedWith(Names.named(proxyAddresses)).to(resolveStr(proxyAddresses, ""));
        this.bindConstant().annotatedWith(Names.named(proxyIpHeader)).to(resolveStr(proxyIpHeader, ""));
        this.bindConstant().annotatedWith(Names.named(customerAutoStatus)).to(resolveBool(customerAutoStatus, false));
        this.bindConstant().annotatedWith(Names.named(adminEmail)).to(resolveStr(adminEmail, ""));
        this.bindConstant().annotatedWith(Names.named(mailchimpUrl)).to(resolveStr(mailchimpUrl, ""));
        this.bindConstant().annotatedWith(Names.named(mailchimpKey)).to(resolveStr(mailchimpKey, ""));
        this.bindConstant().annotatedWith(Names.named(customerSignup)).to(resolveBool(customerSignup, false));
        this.bindConstant().annotatedWith(Names.named(customerSignupCopySettings)).to(resolveBool(customerSignupCopySettings, false));
        this.bindConstant().annotatedWith(Names.named(customerSignupConfigurations)).to(resolveStr(customerSignupConfigurations, ""));
        this.bindConstant().annotatedWith(Names.named(customerSignupSupportEmail)).to(resolveStr(customerSignupSupportEmail, ""));
        this.bindConstant().annotatedWith(Names.named(customerSignupDeviceLimit)).to(resolveStr(customerSignupDeviceLimit, ""));
        this.bindConstant().annotatedWith(Names.named(customerSignupSizeLimit)).to(resolveStr(customerSignupSizeLimit, ""));
        this.bindConstant().annotatedWith(Names.named(customerSignupExpiryDays)).to(resolveStr(customerSignupExpiryDays, ""));
        this.bindConstant().annotatedWith(Names.named(customerSignupDeviceConfig)).to(resolveStr(customerSignupDeviceConfig, ""));

        this.bindConstant().annotatedWith(Names.named(emailRecoverySubj)).to(resolveStr(emailRecoverySubj, ""));
        this.bindConstant().annotatedWith(Names.named(emailRecoveryBody)).to(resolveStr(emailRecoveryBody, ""));
        this.bindConstant().annotatedWith(Names.named(emailSignupSubj)).to(resolveStr(emailSignupSubj, ""));
        this.bindConstant().annotatedWith(Names.named(emailSignupBody)).to(resolveStr(emailSignupBody, ""));
        this.bindConstant().annotatedWith(Names.named(emailSignupCompleteSubj)).to(resolveStr(emailSignupCompleteSubj, ""));
        this.bindConstant().annotatedWith(Names.named(emailSignupCompleteBody)).to(resolveStr(emailSignupCompleteBody, ""));

        this.bindConstant().annotatedWith(Names.named(ldapAdminBind)).to(resolveBool(ldapAdminBind, false));
        this.bindConstant().annotatedWith(Names.named(ldapHost)).to(resolveStr(ldapHost, ""));
        this.bindConstant().annotatedWith(Names.named(ldapPort)).to(resolveInt(ldapPort, 389));
        this.bindConstant().annotatedWith(Names.named(ldapBaseDn)).to(resolveStr(ldapBaseDn, ""));
        this.bindConstant().annotatedWith(Names.named(ldapAdminDn)).to(resolveStr(ldapAdminDn, ""));
        this.bindConstant().annotatedWith(Names.named(ldapAdminPassword)).to(resolveStr(ldapAdminPassword, ""));
        this.bindConstant().annotatedWith(Names.named(ldapUsernameAttribute)).to(resolveStr(ldapUsernameAttribute, ""));
        this.bindConstant().annotatedWith(Names.named(ldapUserDn)).to(resolveStr(ldapUserDn, ""));
        this.bindConstant().annotatedWith(Names.named(ldapDefaultRole)).to(resolveStr(ldapDefaultRole, ""));
        this.bindConstant().annotatedWith(Names.named(ldapCustomerId)).to(resolveInt(ldapCustomerId, 1));
        this.bindConstant().annotatedWith(Names.named(deviceAllowedAddress)).to(resolveStr(deviceAllowedAddress, ""));
        this.bindConstant().annotatedWith(Names.named(uiAllowedAddress)).to(resolveStr(uiAllowedAddress, ""));
        this.bindConstant().annotatedWith(Names.named(apkTrustedUrlParameter)).to(resolveStr(apkTrustedUrlParameter, ""));
        this.bindConstant().annotatedWith(Names.named(jwtSecretKey)).to(resolveStr(jwtSecretKey, ""));
        this.bindConstant().annotatedWith(Names.named(jwtValidity)).to(resolveStr(jwtValidity, ""));
        this.bindConstant().annotatedWith(Names.named(jwtValidityForRememberMe)).to(resolveStr(jwtValidityForRememberMe, ""));
        this.bindConstant().annotatedWith(Names.named(twoFactorEncryptionKey)).to(resolveStr(twoFactorEncryptionKey, ""));
        this.bindConstant().annotatedWith(Names.named(internalUrl)).to(resolveStr(internalUrl, "http://127.0.0.1:8080"));
        this.bindConstant().annotatedWith(Names.named(internalSourceIp)).to(resolveStr(internalSourceIp, "127.0.0.1"));
    }
}
