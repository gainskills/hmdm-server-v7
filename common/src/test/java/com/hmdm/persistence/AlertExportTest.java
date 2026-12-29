package com.hmdm.persistence;

import com.hmdm.persistence.domain.Alert;
import com.hmdm.persistence.mapper.AlertMapper;
import com.hmdm.rest.json.AlertFilter;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AlertExportTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void exportKeepsScopeAndStableOrderAcrossFetchBatches() throws Exception {
        var configuration = new Configuration();
        configuration.getTypeAliasRegistry().registerAlias(Alert.class);
        configuration.addMapper(AlertMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var sql = connection.createStatement()) {
            connection.setAutoCommit(false);
            sql.execute("""
                    CREATE TEMP TABLE alerts(id int primary key, customerid int, deviceid int, createtime bigint);
                    CREATE TEMP TABLE devices(id int, customerid int, number text);
                    CREATE TEMP TABLE users(id int, alldevicesavailable boolean);
                    CREATE TEMP TABLE devicegroups(deviceid int, groupid int);
                    CREATE TEMP TABLE userdevicegroupsaccess(userid int, groupid int);
                    INSERT INTO users VALUES (9,false);
                    INSERT INTO devices VALUES (1,10,'z'),(2,10,'a'),(3,10,'hidden');
                    INSERT INTO devicegroups VALUES (1,8),(2,8),(3,7);
                    INSERT INTO userdevicegroupsaccess VALUES (9,8);
                    INSERT INTO alerts SELECT id,10,1,100 FROM generate_series(504,1,-1) AS id;
                    INSERT INTO alerts VALUES (505,10,2,100),(506,10,3,100),(507,11,1,100);
                    """);
            try (var session = new SqlSessionFactoryBuilder().build(configuration).openSession(connection)) {
                var mapper = session.getMapper(AlertMapper.class);
                var filter = new AlertFilter();
                filter.setCustomerId(10);
                filter.setUserId(9);
                filter.setSortValue("deviceNumber");
                filter.setPageSize(1);
                filter.setExport(true);

                var ids = new ArrayList<Integer>();
                try (var cursor = mapper.exportAlerts(filter)) {
                    for (var row : cursor) ids.add(row.getId());
                }
                var expected = new ArrayList<>(List.of(505));
                for (int id = 1; id <= 504; id++) expected.add(id);
                assertEquals(expected, ids);
                assertEquals(505, mapper.countAll(filter));
                assertEquals(List.of(505), mapper.findAll(filter).stream().map(Alert::getId).toList());
                filter.setPageNum(2);
                assertEquals(List.of(1), mapper.findAll(filter).stream().map(Alert::getId).toList());
            }
        }
    }
}
