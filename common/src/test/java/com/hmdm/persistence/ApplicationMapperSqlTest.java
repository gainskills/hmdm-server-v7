package com.hmdm.persistence;

import com.hmdm.persistence.mapper.ApplicationMapper;
import java.util.Map;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.type.ArrayTypeHandler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApplicationMapperSqlTest {
    @Test
    void sharedApkCheckBindsOneArrayAcrossAllArchitectures() {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(ApplicationMapper.class);
        var statement = config.getMappedStatement(ApplicationMapper.class.getName() + ".findReferencedApkUrls");
        var bound = statement.getBoundSql(Map.of("urls", new String[]{"a.apk", "b.apk"}));
        var sql = bound.getSql();
        assertTrue(sql.contains("ANY(?)"));
        assertTrue(sql.contains("v.urlArmeabi"));
        assertTrue(sql.contains("v.urlArm64"));
        assertTrue(sql.contains("apk.url IS NOT NULL"));
        assertFalse(sql.contains("(?<"));
        assertEquals(1, bound.getParameterMappings().size());
        var parameter = bound.getParameterMappings().getFirst();
        assertEquals("urls", parameter.getProperty());
        assertInstanceOf(ArrayTypeHandler.class, parameter.getTypeHandler());
    }
}
