/*
 * Headwind MDM: Open Source Android MDM Software https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations
 * under the License.
 */

package com.hmdm.plugins.devicelog.persistence.postgres.dao.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import java.util.HashMap;
import java.util.Map;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * <p>Guards the tenant-isolation predicates on the Device Log purge and search statements.</p>
 *
 * <p>Generated-SQL guards run without a database. Behavioral fixtures require an explicit
 * HMDM_TEST_PG_URL; skipped fixtures are not evidence of runtime isolation.</p>
 */
class PostgresDeviceLogMapperSqlTest {

    private static Configuration configuration;
    private static String purgeSql;
    private static int purgeParameterCount;

    @BeforeAll
    static void buildConfiguration() {
        configuration = new Configuration();
        // Aliases must be registered BEFORE the mapper is added: PostgresDeviceLogMapper.xml refers to
        // types by simple name, and a programmatic Configuration resolves them at parse time with no
        // deferral (unlike the mybatis-guice DSL used in production).
        configuration
                .getTypeAliasRegistry()
                .registerAliases("com.hmdm.plugins.devicelog.persistence.postgres.dao.domain");
        configuration.addMapper(PostgresDeviceLogMapper.class);

        MappedStatement purge =
                configuration.getMappedStatement(PostgresDeviceLogMapper.class.getName() + ".purgeLogRecords");
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("customerId", 1);
        BoundSql boundSql = purge.getBoundSql(parameters);
        purgeSql = boundSql.getSql();
        purgeParameterCount = boundSql.getParameterMappings().size();
    }

    private static String selectSql(String statementId) {
        DeviceLogFilter filter = new DeviceLogFilter();
        filter.setCustomerId(1);
        filter.setUserId(1);
        return configuration
                .getMappedStatement(PostgresDeviceLogMapper.class.getName() + "." + statementId)
                .getBoundSql(filter)
                .getSql()
                .toLowerCase();
    }

    @Test
    void settingsResolveSharedApplicationsThroughOwner() {
        String sql = selectSql("findPluginSettingsByCustomerId");
        assertTrue(sql.contains("a.customerid = settings.customerid"));
        assertTrue(sql.contains("owner.id = a.customerid and owner.master"));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresInheritanceCopiesOnlyPortableRulesWithoutChangingDonorIds() throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(configuration).openSession(connection);
             var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TEMP TABLE customers(id int, master boolean);
                    CREATE TEMP TABLE applications(id int, customerId int);
                    CREATE TEMP TABLE plugin_devicelog_settings(id int, customerId int);
                    CREATE TEMP TABLE plugin_devicelog_settings_rules(id serial, settingId int, name text,
                        active boolean, applicationId int, severity text, filter text, groupId int, configurationId int);
                    CREATE TEMP TABLE plugin_devicelog_setting_rule_devices(ruleId int, deviceId int);
                    INSERT INTO customers VALUES (1,false),(2,true),(10,false),(11,false);
                    INSERT INTO applications VALUES (1,1),(2,2),(10,10),(11,11);
                    INSERT INTO plugin_devicelog_settings VALUES (1,1),(20,10);
                    INSERT INTO plugin_devicelog_settings_rules(settingId,name,applicationId,groupId,configurationId)
                        VALUES (1,'global',null,null,null), (1,'shared',2,null,null), (1,'destination',10,null,null),
                            (1,'donor-local',1,null,null), (1,'foreign',11,null,null),
                            (1,'group',null,8,null), (1,'configuration',null,null,9),
                            (1,'device',null,null,null), (1,'missing-app',99,null,null);
                    INSERT INTO plugin_devicelog_setting_rule_devices VALUES (8,123);
                    """);
            var mapper = session.getMapper(PostgresDeviceLogMapper.class);
            assertEquals(10, mapper.lockSettingsCustomer(10));
            assertEquals(3, mapper.copyPortableSettingsRules(20, 10));
            try (var result = sql.executeQuery("SELECT name FROM plugin_devicelog_settings_rules WHERE settingId=20 ORDER BY name")) {
                var names = new java.util.ArrayList<String>();
                while (result.next()) names.add(result.getString(1));
                assertEquals(java.util.List.of("destination", "global", "shared"), names);
            }
            try (var result = sql.executeQuery("SELECT count(*) FROM plugin_devicelog_settings_rules WHERE settingId=1 AND id BETWEEN 1 AND 9")) {
                result.next();
                assertEquals(9, result.getInt(1));
            }
        }
    }

    @Test
    void explicitTargetsRequireTenantAndDeviceGroupAccess() {
        String sql = selectSql("getAccessibleRuleDevices");
        assertTrue(sql.contains("u.customerid = d.customerid"));
        assertTrue(sql.contains("d.customerid = ?"));
        assertTrue(sql.contains("d.id = any(?)"));
        assertTrue(sql.contains("u.alldevicesavailable or exists"));
        assertTrue(sql.contains("g.customerid = d.customerid"));
        assertTrue(sql.contains("a.groupid = g.id and a.userid = u.id"));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void searchCountExportAndTargetsRespectTenantGroupsAndFiltersOnPostgres() throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TEMP TABLE users(id int, customerid int, alldevicesavailable boolean);
                    CREATE TEMP TABLE devices(id int, customerid int, number text, oldnumber text);
                    CREATE TEMP TABLE groups(id int, customerid int);
                    CREATE TEMP TABLE devicegroups(deviceid int, groupid int);
                    CREATE TEMP TABLE applications(id int, pkg text);
                    CREATE TEMP TABLE plugin_devicelog_log(id int, deviceid int, customerid int,
                        applicationid int, createtime bigint, message text, severityOrder int);
                    INSERT INTO applications VALUES (100,'pkg.logs'),(101,'pkg.other');
                    INSERT INTO plugin_devicelog_log VALUES (1,1,10,100,100,'visible',1),(2,2,10,101,101,'hidden',2),
                        (3,1,11,100,102,'foreign',1),(4,1,10,101,103,'followup',3),(5,3,11,100,100,'foreign-device',1);
                    CREATE TEMP TABLE userdevicegroupsaccess(userid int, groupid int);
                    INSERT INTO users VALUES (42,10,false),(43,10,true),(44,11,true);
                    INSERT INTO devices VALUES (1,10,'one','old'),(2,10,'two',null),(3,11,'foreign',null);
                    INSERT INTO groups VALUES (8,10),(9,11);
                    INSERT INTO devicegroups VALUES (1,8),(2,9),(3,8);
                    INSERT INTO userdevicegroupsaccess VALUES (42,8),(42,9);
                    """);
            try (var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder()
                    .build(configuration).openSession(connection)) {
                var mapper = session.getMapper(PostgresDeviceLogMapper.class);
                assertEquals(1, mapper.lockLogDevice(1, 10));
                org.junit.jupiter.api.Assertions.assertNull(mapper.lockLogDevice(1, 11));
                org.junit.jupiter.api.Assertions.assertNull(mapper.lockLogDevice(99, 10));
                var filter = new DeviceLogFilter();
                filter.setCustomerId(10);
                filter.setUserId(42);
                filter.setExport(true);
                try (var cursor = mapper.exportLogRecords(filter)) {
                    var rows = cursor.iterator();
                    assertEquals("visible", rows.next().getMessage());
                    assertEquals("followup", rows.next().getMessage());
                    org.junit.jupiter.api.Assertions.assertFalse(rows.hasNext());
                }
                for (int userId : java.util.List.of(42, 43)) {
                    for (String scope : java.util.List.of("all", "device", "application", "severity", "message", "dates")) {
                        var search = new DeviceLogFilter();
                        search.setCustomerId(10);
                        search.setUserId(userId);
                        java.util.List<Integer> expected = switch (scope) {
                            case "device" -> {
                                search.setDeviceFilter("two");
                                yield userId == 42 ? java.util.List.of() : java.util.List.of(2);
                            }
                            case "application" -> {
                                search.setApplicationFilter("pkg.logs");
                                yield java.util.List.of(1);
                            }
                            case "severity" -> {
                                search.setSeverity(1);
                                yield java.util.List.of(1);
                            }
                            case "message" -> {
                                search.setMessageFilter("%visible%");
                                yield java.util.List.of(1);
                            }
                            case "dates" -> {
                                search.setDateFrom(new java.util.Date(101));
                                search.setDateTo(new java.util.Date(103));
                                yield userId == 42 ? java.util.List.of(4) : java.util.List.of(4, 2);
                            }
                            default -> userId == 42 ? java.util.List.of(4, 1) : java.util.List.of(4, 2, 1);
                        };
                        assertEquals(expected, mapper.findAllLogRecordsByCustomerId(search).stream()
                                .map(record -> record.getId()).toList(), userId + ":" + scope);
                        assertEquals((long) expected.size(), mapper.countAll(search), userId + ":" + scope);
                    }
                }
                Integer[] ids = {1, 2, 3};
                var restricted = mapper.getAccessibleRuleDevices(10, 42, ids);
                assertEquals(1, restricted.size());
                assertEquals("old", restricted.getFirst().getOldNumber());
                assertEquals(2, mapper.getAccessibleRuleDevices(10, 43, ids).size());
                assertTrue(mapper.getAccessibleRuleDevices(10, 44, ids).isEmpty());
            }
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void settingsRespectApplicationOwnershipOnPostgres() throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TEMP TABLE customers(id int, master boolean);
                    CREATE TEMP TABLE applications(id int, customerid int, pkg text);
                    CREATE TEMP TABLE configurations(id int, customerid int, name text);
                    CREATE TEMP TABLE groups(id int, customerid int, name text);
                    CREATE TEMP TABLE devices(id int, customerid int, number text);
                    CREATE TEMP TABLE plugin_devicelog_settings(id int, customerid int, logspreserveperiod int);
                    CREATE TEMP TABLE plugin_devicelog_settings_rules(id int, settingid int, name text,
                        active boolean, applicationid int, severity text, filter text, groupid int, configurationid int);
                    CREATE TEMP TABLE plugin_devicelog_setting_rule_devices(ruleid int, deviceid int);
                    INSERT INTO customers VALUES (1,false),(2,true),(3,false);
                    INSERT INTO applications VALUES (1,1,'own'),(2,2,'shared'),(3,3,'foreign');
                    INSERT INTO plugin_devicelog_settings VALUES (1,1,30);
                    INSERT INTO plugin_devicelog_settings_rules(id,settingid,name,applicationid)
                        VALUES (1,1,'a',1),(2,1,'b',2),(3,1,'c',3);
                    """);
            try (var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder()
                    .build(configuration).openSession(connection)) {
                var rules = session.getMapper(PostgresDeviceLogMapper.class)
                        .findPluginSettingsByCustomerId(1).getRules();
                assertEquals(3, rules.size());
                assertEquals("own", rules.get(0).getApplicationPkg());
                assertEquals("shared", rules.get(1).getApplicationPkg());
                org.junit.jupiter.api.Assertions.assertNull(rules.get(2).getApplicationPkg());
            }
        }
    }

    /** Everything up to the opening parenthesis of the cutoff subquery. */
    private static String purgeOuterClause() {
        int subqueryStart = purgeSql.indexOf('(');
        return (subqueryStart < 0 ? purgeSql : purgeSql.substring(0, subqueryStart)).toLowerCase();
    }

    @Test
    void purgeFiltersOnCustomerIdOutsideTheCutoffSubquery() {
        assertTrue(
                purgeOuterClause().contains("customerid"),
                "The DELETE has no customerId predicate of its own, so it deletes every customer's "
                        + "records older than this customer's cutoff. Outer clause was: " + purgeOuterClause());
    }

    @Test
    void purgeBindsCustomerIdTwice() {
        assertEquals(2, purgeParameterCount, "Expected customerId to be bound in both the outer DELETE and the subquery");
    }

    @Test
    void exportUsesScopedCursorWithoutOffset() {
        var sql = selectSql("exportLogRecords");
        assertTrue(sql.contains("data.customerid =") && sql.contains("userdevicegroupsaccess"));
        assertTrue(!sql.contains("offset") && !sql.contains("limit"));
        assertEquals(500, configuration.getMappedStatement(PostgresDeviceLogMapper.class.getName()
                + ".exportLogRecords").getFetchSize());
    }

    @Test
    void findAllFiltersOnTheLogRowsOwnCustomerId() {
        // devices.customerId is the device's owner; data.customerId is the log row's own tenant. A row
        // whose data.customerId differs from its device's owner is visible to the wrong tenant unless
        // both predicates are present.
        assertTrue(
                selectSql("findAllLogRecordsByCustomerId").contains("data.customerid ="),
                "findAllLogRecordsByCustomerId filters only on the device owner, not on the log row's own customerId");
    }

    @Test
    void countAllFiltersOnTheLogRowsOwnCustomerId() {
        assertTrue(
                selectSql("countAll").contains("data.customerid ="),
                "countAll filters only on the device owner, not on the log row's own customerId");
    }

}
