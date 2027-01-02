package com.guide.admin;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.guide.async.enums.IngestStage;
import com.guide.async.enums.IngestStatus;
import com.guide.auth.dto.SysConfigAdminDTO;
import com.guide.auth.entity.UserSettings;
import com.guide.auth.enums.ColorMode;
import com.guide.auth.enums.CompanionId;
import com.guide.auth.enums.NotifySound;
import com.guide.auth.enums.ProfileCandidateNotify;
import com.guide.auth.enums.TurnDoneNotify;
import com.guide.auth.enums.UiFontFamily;
import com.guide.auth.enums.UserStatus;
import com.guide.auth.enums.VisitCareNotify;
import com.guide.auth.service.SysConfigAdminService;
import com.guide.auth.service.SysConfigService;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.chat.enums.SessionStatus;
import com.guide.common.model.LayoutBlock;
import com.guide.kb.enums.DocStatus;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.CandidateOp;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.CandidateStatus;
import com.guide.memory.enums.MemoryStatus;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 数据库契约守卫（见《数据库设计.md》）：
 * 直接解析 scripts/sql/mysql_init.sql 与服务端源码/常量，防止 SQL 结构、唯一键防线、
 * sys_config 白名单与枚举默认值悄悄漂移。
 */
class SchemaContractTest {

    private static final Pattern TABLE_PATTERN = Pattern.compile(
            "CREATE\\s+TABLE\\s+IF\\s+NOT\\s+EXISTS\\s+`([a-z0-9_]+)`\\s*\\((.*?)\\)\\s*ENGINE=",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern COLUMN_PATTERN = Pattern.compile(
            "^\\s*`([a-z0-9_]+)`\\s+(.+?),?\\s*$",
            Pattern.MULTILINE);
    private static final Pattern DEFAULT_STR_PATTERN = Pattern.compile(
            "DEFAULT\\s+'([^']+)'",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNIQUE_KEY_PATTERN = Pattern.compile(
            "^\\s*UNIQUE\\s+KEY\\s+`[^`]+`\\s*\\(([^)]+)\\)",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE);
    private static final Pattern SYS_CONFIG_INSERT_PATTERN = Pattern.compile(
            "INSERT\\s+INTO\\s+`sys_config`\\s*\\([^)]+\\)\\s*VALUES\\s*(.*?)ON\\s+DUPLICATE\\s+KEY\\s+UPDATE",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern SYS_CONFIG_ROW_PATTERN = Pattern.compile(
            "\\(\\s*'[^']+'\\s*,\\s*'([^']+)'\\s*,\\s*'([^']*)'\\s*,\\s*'[^']*'\\s*\\)");

    private static final Set<String> APPEND_ONLY_TABLES = Set.of("chat_tool_trace", "user_memory_log", "chat_token_usage");

    private record TableDef(String name, Map<String, String> columns, List<Set<String>> uniqueKeys) {
    }

    @Test
    void allBusinessTablesFollowCommonColumnsContract() throws IOException {
        Map<String, TableDef> tables = parseTables();
        assertFalse(tables.isEmpty(), "未从 mysql_init.sql 解析到任何表");

        for (TableDef table : tables.values()) {
            assertTrue(table.columns().containsKey("id"), table.name() + " 缺少公共主键 id");
            assertTrue(table.columns().containsKey("created_at"), table.name() + " 缺少公共字段 created_at");
            if (APPEND_ONLY_TABLES.contains(table.name())) {
                assertFalse(table.columns().containsKey("deleted"),
                        "append-only 表 " + table.name() + " 不应包含 deleted");
                assertFalse(table.columns().containsKey("updated_at"),
                        "append-only 表 " + table.name() + " 不应包含 updated_at");
            } else {
                assertTrue(table.columns().containsKey("deleted"), table.name() + " 缺少公共字段 deleted");
                assertTrue(table.columns().containsKey("updated_at"), table.name() + " 缺少公共字段 updated_at");
            }
        }
    }

    @Test
    void memoryMappingMatchesTheInitializedTable() throws IOException {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        var mapping = TableInfoHelper.initTableInfo(assistant, Memory.class);
        Set<String> mapped = new HashSet<>();
        mapped.add(mapping.getKeyColumn());
        mapping.getFieldList().forEach(field -> mapped.add(field.getColumn()));

        Set<String> columns = parseTables().get("user_memory").columns().keySet();
        assertEquals(columns, mapped, "MyBatis 默认查询列必须与 user_memory 一致");
        assertTrue(columns.containsAll(Set.of("observed_at", "valid_to", "status")));
        assertFalse(columns.contains("valid_from"), "记忆没有独立的生效起始日");
    }

    @Test
    void logicalDeleteWithUniqueKeyTablesAreGuarded() throws IOException {
        Map<String, TableDef> tables = parseTables();
        Set<String> riskyTables = new HashSet<>();
        for (TableDef table : tables.values()) {
            if (!table.columns().containsKey("deleted")) {
                continue;
            }
            boolean hasUniqueWithoutDeleted = table.uniqueKeys().stream()
                    .anyMatch(cols -> !cols.contains("deleted"));
            if (hasUniqueWithoutDeleted) {
                riskyTables.add(table.name());
            }
        }

        // 新增表若同时带 deleted 与不含 deleted 的唯一键，必须补物理查重防线并同步登记到此处
        Set<String> expectedRisky = Set.of(
                "user", "sensitive_word", "sys_config",
                "user_health_profile", "health_tag", "user_settings"
        );
        assertEquals(expectedRisky, riskyTables,
                "含 deleted + 物理唯一键的表集合发生变化，请核对物理查重防线（countIncludingDeleted）");

        Path root = repoRoot();
        List<Path> guardedMappers = List.of(
                root.resolve("backend/auth/src/main/java/com/guide/auth/mapper/SensitiveWordMapper.java"),
                root.resolve("backend/auth/src/main/java/com/guide/auth/mapper/UserHealthProfileMapper.java"),
                root.resolve("backend/auth/src/main/java/com/guide/auth/mapper/HealthTagMapper.java"),
                root.resolve("backend/auth/src/main/java/com/guide/auth/mapper/UserSettingsMapper.java")
        );
        for (Path mapper : guardedMappers) {
            String src = Files.readString(mapper, StandardCharsets.UTF_8);
            assertTrue(src.contains("countIncludingDeleted"),
                    mapper.getFileName() + " 必须声明物理存在性查询 countIncludingDeleted");
        }
    }

    @Test
    void sysConfigSeedsMatchServiceConstantsAndAdminWhitelist() throws Exception {
        Map<String, String> sqlSeeds = parseSysConfigSeeds();

        Set<String> serviceKeys = new HashSet<>();
        for (Field field : SysConfigService.class.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers())
                    && Modifier.isStatic(field.getModifiers())
                    && Modifier.isFinal(field.getModifiers())
                    && field.getType() == String.class
                    && field.getName().startsWith("KEY_")) {
                serviceKeys.add((String) field.get(null));
            }
        }
        assertEquals(serviceKeys, sqlSeeds.keySet(),
                "mysql_init.sql 的 sys_config 种子键与 SysConfigService.KEY_* 常量不一致");

        SysConfigService mockConfig = mock(SysConfigService.class);
        when(mockConfig.get(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(1));
        SysConfigAdminService adminService = new SysConfigAdminService(null, mockConfig);
        List<SysConfigAdminDTO.ParamVO> managed = adminService.listParams(null);

        assertFalse(managed.isEmpty(), "管理端白名单不应为空");
        for (SysConfigAdminDTO.ParamVO param : managed) {
            assertTrue(sqlSeeds.containsKey(param.getKey()),
                    "管理端白名单键 " + param.getKey() + " 缺少 sys_config SQL 种子");
            assertEquals(sqlSeeds.get(param.getKey()), param.getDefaultValue(),
                    "键 " + param.getKey() + " 的代码默认值与 mysql_init.sql 种子不一致");
            assertFalse(param.getKey().startsWith("ingest."),
                    "ingest.* 运维参数不应进入管理端白名单: " + param.getKey());
            assertFalse(param.getKey().startsWith("memory."),
                    "memory.* 参数不应进入管理端白名单: " + param.getKey());
        }
    }

    @Test
    void enumColumnDefaultsInSqlAreValidCodes() throws IOException {
        Map<String, TableDef> tables = parseTables();

        checkDefault(tables, "user", "status", UserStatus.class);
        checkDefault(tables, "chat_session", "status", SessionStatus.class);
        checkDefault(tables, "chat_checkpoint", "status", CheckpointStatus.class);
        checkDefault(tables, "kb_doc", "status", DocStatus.class);
        checkDefault(tables, "kb_chunk", "chunk_type", LayoutBlock.BlockType.class);
        checkDefault(tables, "ingest_task", "stage", IngestStage.class);
        checkDefault(tables, "ingest_task", "status", IngestStatus.class);
        checkDefault(tables, "user_memory", "status", MemoryStatus.class);
        checkDefault(tables, "profile_candidate", "op", CandidateOp.class);
        checkDefault(tables, "profile_candidate", "status", CandidateStatus.class);
        checkDefault(tables, "profile_candidate", "relation", CandidateRelation.class);
        checkDefault(tables, "user_settings", "color_mode", ColorMode.class);
        checkDefault(tables, "user_settings", "font_family", UiFontFamily.class);
        checkDefault(tables, "user_settings", "turn_done_notify", TurnDoneNotify.class);
        checkDefault(tables, "user_settings", "notify_sound", NotifySound.class);
        checkDefault(tables, "user_settings", "notify_profile_candidate", ProfileCandidateNotify.class);
        checkDefault(tables, "user_settings", "notify_visit_care", VisitCareNotify.class);
        checkDefault(tables, "user_settings", "companion_id", CompanionId.class);
        checkDefault(tables, "user_settings", "custom_companion_base", CompanionId.class);
    }

    private static void checkDefault(Map<String, TableDef> tables, String tableName, String colName,
                                     Class<? extends Enum<?>> enumClass) {
        TableDef table = tables.get(tableName);
        assertNotNull(table, "缺少表 " + tableName);
        String def = table.columns().get(colName);
        assertNotNull(def, tableName + " 缺少列 " + colName);
        Matcher m = DEFAULT_STR_PATTERN.matcher(def);
        assertTrue(m.find(), tableName + "." + colName + " 缺少字符串 DEFAULT: " + def);
        String defaultCode = m.group(1);

        Set<String> validCodes = new HashSet<>();
        for (Enum<?> c : enumClass.getEnumConstants()) {
            validCodes.add(codeOf(c));
        }
        assertTrue(validCodes.contains(defaultCode),
                tableName + "." + colName + " 的 SQL DEFAULT '" + defaultCode
                        + "' 不在枚举 " + enumClass.getSimpleName() + " 取值内 " + validCodes);
    }

    private static String codeOf(Enum<?> constant) {
        for (Field field : constant.getDeclaringClass().getDeclaredFields()) {
            if (field.isAnnotationPresent(EnumValue.class)) {
                field.setAccessible(true);
                try {
                    return (String) field.get(constant);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        throw new IllegalStateException("缺少 @EnumValue 字段: " + constant.getDeclaringClass().getName());
    }

    @Test
    void patientActivityMigrationPreservesTheFreshSchemaAndDoesNotInventHistory() throws IOException {
        String migration = Files.readString(repoRoot().resolve("scripts/sql/mysql_patient_activity.sql"), StandardCharsets.UTF_8);
        var tables = parseTables();
        var usage = tables.get("chat_token_usage");
        assertEquals(Set.of("id", "session_id", "message_id", "prompt_tokens", "completion_tokens",
                "total_tokens", "created_at"), usage.columns().keySet());
        assertEquals(usage, parseTables(migration).get("chat_token_usage"));
        assertTrue(tables.get("guide_record").columns().containsKey("registered_at"));
        assertTrue(migration.contains("information_schema.COLUMNS"));
        assertTrue(migration.contains("ADD COLUMN registered_at DATETIME NULL"));
        String sqlNoComments = migration.replaceAll("(?m)^\\s*--.*$", "");
        assertFalse(Pattern.compile("(?i)(?<!ON\\s)\\bUPDATE\\s+|\\b(?:DELETE|INSERT)\\s+").matcher(sqlNoComments).find(),
                "迁移脚本不应包含 INSERT/UPDATE/DELETE DML 语句");
    }

    @Test
    void userSettingsMappingAndMigrationMatchInitializedTable() throws IOException {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        var mapping = TableInfoHelper.initTableInfo(assistant, UserSettings.class);
        Set<String> mapped = new HashSet<>();
        mapped.add(mapping.getKeyColumn());
        mapping.getFieldList().forEach(field -> mapped.add(field.getColumn()));

        var tables = parseTables();
        var initialized = tables.get("user_settings");
        assertNotNull(initialized, "mysql_init.sql 缺少 user_settings");
        assertEquals(initialized.columns().keySet(), mapped, "MyBatis 默认映射列必须与 user_settings 一致");

        String migration = Files.readString(repoRoot().resolve("scripts/sql/mysql_user_settings.sql"), StandardCharsets.UTF_8);
        assertEquals(initialized, parseTables(migration).get("user_settings"),
                "mysql_user_settings.sql 须与 mysql_init.sql 中的 user_settings 完全一致");
        String sqlNoComments = migration.replaceAll("(?m)^\\s*--.*$", "");
        assertFalse(Pattern.compile("(?i)(?<!ON\\s)\\bUPDATE\\s+|\\b(?:DELETE|INSERT)\\s+").matcher(sqlNoComments).find(),
                "迁移脚本不应包含 INSERT/UPDATE/DELETE DML 语句");
    }

    private static Map<String, TableDef> parseTables() throws IOException {
        return parseTables(Files.readString(repoRoot().resolve("scripts/sql/mysql_init.sql"), StandardCharsets.UTF_8));
    }

    private static Map<String, TableDef> parseTables(String sql) {
        Map<String, TableDef> result = new LinkedHashMap<>();
        Matcher tableMatcher = TABLE_PATTERN.matcher(sql);
        while (tableMatcher.find()) {
            String name = tableMatcher.group(1);
            String body = tableMatcher.group(2);

            Map<String, String> columns = new LinkedHashMap<>();
            Matcher colMatcher = COLUMN_PATTERN.matcher(body);
            while (colMatcher.find()) {
                columns.put(colMatcher.group(1), colMatcher.group(2).trim());
            }

            List<Set<String>> uniqueKeys = new java.util.ArrayList<>();
            Matcher ukMatcher = UNIQUE_KEY_PATTERN.matcher(body);
            while (ukMatcher.find()) {
                Set<String> cols = new HashSet<>();
                Matcher nameMatcher = Pattern.compile("`([a-z0-9_]+)`").matcher(ukMatcher.group(1));
                while (nameMatcher.find()) {
                    cols.add(nameMatcher.group(1));
                }
                uniqueKeys.add(cols);
            }
            result.put(name, new TableDef(name, columns, uniqueKeys));
        }
        return result;
    }

    private static Map<String, String> parseSysConfigSeeds() throws IOException {
        String sql = Files.readString(repoRoot().resolve("scripts/sql/mysql_init.sql"), StandardCharsets.UTF_8);
        Matcher insertMatcher = SYS_CONFIG_INSERT_PATTERN.matcher(sql);
        assertTrue(insertMatcher.find(), "mysql_init.sql 未找到 sys_config INSERT 块");
        String valuesBlock = insertMatcher.group(1);

        Map<String, String> seeds = new HashMap<>();
        Matcher rowMatcher = SYS_CONFIG_ROW_PATTERN.matcher(valuesBlock);
        while (rowMatcher.find()) {
            String key = rowMatcher.group(1);
            String val = rowMatcher.group(2);
            assertFalse(seeds.containsKey(key), "mysql_init.sql sys_config 存在重复键: " + key);
            seeds.put(key, val);
        }
        return seeds;
    }

    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            if (Files.isDirectory(dir.resolve("backend"))
                    && Files.exists(dir.resolve("scripts/sql/mysql_init.sql"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("无法定位仓库根目录");
    }
}
