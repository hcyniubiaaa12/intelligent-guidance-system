package com.guide.admin;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.guide.async.enums.IngestStage;
import com.guide.async.enums.IngestStatus;
import com.guide.auth.enums.ColorMode;
import com.guide.auth.enums.CompanionId;
import com.guide.auth.enums.Gender;
import com.guide.auth.enums.HealthTagType;
import com.guide.auth.enums.NotifySound;
import com.guide.auth.enums.ProfileCandidateNotify;
import com.guide.auth.enums.SensitiveWordType;
import com.guide.auth.enums.TurnDoneNotify;
import com.guide.auth.enums.UiFontFamily;
import com.guide.auth.enums.UserRole;
import com.guide.auth.enums.UserStatus;
import com.guide.auth.enums.ViolationLevel;
import com.guide.auth.enums.VisitCareNotify;
import com.guide.chat.enums.CheckpointStage;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.common.model.LayoutBlock;
import com.guide.feedback.enums.FilterAction;
import com.guide.kb.enums.DocFailType;
import com.guide.kb.enums.DocStatus;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateOp;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.CandidateStatus;
import com.guide.memory.enums.MemoryActor;
import com.guide.memory.enums.MemoryOp;
import com.guide.memory.enums.MemoryStatus;
import com.guide.memory.enums.MemoryType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 枚举字段规范校验（见《数据库设计.md》§0）：
 * 入库编码值必须是全小写，且与枚举常量名一一对应——防止 Java 与数据库两端语义漂移。
 */
class EnumConventionTest {

    /** 全部需要入库装载的枚举（新增枚举时同步登记；allEnumValueEnumsAreRegistered 会自动兜底抓漏） */
    private static final List<Class<? extends Enum<?>>> ENUM_TYPES = List.of(
            UserRole.class, UserStatus.class, SensitiveWordType.class, ViolationLevel.class,
            SessionStatus.class, MessageRole.class, RegisterSource.class, ToolTraceStatus.class,
            CheckpointStatus.class, CheckpointStage.class,
            DocStatus.class, DocFailType.class,
            FilterAction.class,
            IngestStage.class, IngestStatus.class,
            // 健康档案：性别入库（male/female）、标签词表类别（chronic/medication/allergy/surgery）。
            // AgeRange 刻意不在列——年龄段编码天然含数字与连字符（0-3 / 60+），不满足本约定的
            // "全小写字母+下划线"，故按受控字符串处理（见 AgeRange 类注释）。
            Gender.class, HealthTagType.class,
            ColorMode.class, UiFontFamily.class, TurnDoneNotify.class,
            NotifySound.class, ProfileCandidateNotify.class, VisitCareNotify.class, CompanionId.class,
            // 块类型落在 kb_chunk.chunk_type（VARCHAR），新加的 figure/image/formula/code/header/footer
            // 也必须遵守"编码值 = 常量名小写"这条约定，否则库里会出现两套写法的同一个类型
            LayoutBlock.BlockType.class,
            // 长期记忆：类型 / 状态 / 操作 / 操作者四个入库枚举
            MemoryType.class, MemoryStatus.class, MemoryOp.class, MemoryActor.class,
            // 档案候选：目标字段 / 操作类型 / 比较关系 / 状态（profile_candidate.field / op / relation / status）
            CandidateField.class, CandidateOp.class, CandidateRelation.class, CandidateStatus.class
    );

    @Test
    void codeValuesAreLowercaseAndMatchConstantName() {
        for (Class<? extends Enum<?>> type : ENUM_TYPES) {
            for (Enum<?> constant : type.getEnumConstants()) {
                String code = codeOf(constant);
                assertTrue(code.matches("[a-z_]+"),
                        type.getSimpleName() + "." + constant.name() + " 编码值必须全小写: " + code);
                assertEquals(constant.name().toLowerCase(), code,
                        type.getSimpleName() + "." + constant.name() + " 编码值应与常量名小写形式一致");
            }
        }
    }

    @Test
    void everyEnumDeclaresExactlyOneEnumValueField() {
        for (Class<? extends Enum<?>> type : ENUM_TYPES) {
            int annotated = 0;
            for (Field field : type.getDeclaredFields()) {
                if (field.isAnnotationPresent(EnumValue.class)) {
                    annotated++;
                    assertEquals(String.class, field.getType(),
                            type.getSimpleName() + " 的 @EnumValue 字段必须是 String");
                }
            }
            assertEquals(1, annotated, type.getSimpleName() + " 必须且只能有一个 @EnumValue 字段");
        }
    }

    @Test
    void allEnumValueEnumsAreRegistered() throws Exception {
        Set<Class<?>> discovered = new HashSet<>();
        Path backendDir = repoRoot().resolve("backend");
        try (Stream<Path> walk = Files.walk(backendDir)) {
            List<Path> candidates = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().replace('\\', '/').contains("/src/main/java/"))
                    .filter(p -> p.toString().endsWith(".java"))
                    .toList();
            for (Path javaFile : candidates) {
                String src = Files.readString(javaFile, StandardCharsets.UTF_8);
                if (!src.contains("@EnumValue")) {
                    continue;
                }
                String normalized = javaFile.toString().replace('\\', '/');
                int idx = normalized.indexOf("/src/main/java/");
                String fqcn = normalized.substring(idx + "/src/main/java/".length(), normalized.length() - 5)
                        .replace('/', '.');
                Class<?> topLevel = Class.forName(fqcn, false, getClass().getClassLoader());
                collectEnumValueClasses(topLevel, discovered);
            }
        }

        Set<Class<?>> registered = new HashSet<>(ENUM_TYPES);
        assertEquals(ENUM_TYPES.size(), registered.size(), "ENUM_TYPES 存在重复登记的枚举");

        List<String> missing = new ArrayList<>();
        for (Class<?> enumType : discovered) {
            if (!registered.contains(enumType)) {
                missing.add(enumType.getName());
            }
        }
        assertTrue(missing.isEmpty(),
                "发现未登记到 EnumConventionTest.ENUM_TYPES 的 @EnumValue 枚举: " + missing);
    }

    private static void collectEnumValueClasses(Class<?> clazz, Set<Class<?>> out) {
        if (clazz.isEnum()) {
            for (Field field : clazz.getDeclaredFields()) {
                if (field.isAnnotationPresent(EnumValue.class)) {
                    out.add(clazz);
                    break;
                }
            }
        }
        for (Class<?> nested : clazz.getDeclaredClasses()) {
            collectEnumValueClasses(nested, out);
        }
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

    /** 反射读取 @EnumValue 标注字段的编码值 */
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
        return fail("缺少 @EnumValue 字段: " + constant.getDeclaringClass().getName());
    }
}
