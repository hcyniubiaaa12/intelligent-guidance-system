-- ============================================================
-- 基础医学术语白名单种子（medical_term，source=manual）—— 存量库按需执行
--
-- 背景：术语没有启动种子（2026-10-17 起空表是合法状态），只靠管理端人工新增
--       或链路 B 入库抽取生长。新环境若只跑种子语料、没有经链路 B 上传文档，
--       medical_term 会接近空表，mustRetrieve / 信息充足性门槛会大面积失效。
--       本脚本补齐 75 条常见基础部位 / 症状词（20 part + 55 symptom），
--       与 2026-12-03 本地库手工补齐的口径一致。
--
-- 用法（MySQL CLI）：
--   mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/medical_term_seed_migration.sql
--
-- 幂等：INSERT IGNORE + uk_mt_term_type(term,type)。已存在的同词（含已逻辑删除行）
--       会被数据库唯一键忽略——刻意不复活人工删除过的词（见《数据库设计.md》§0.1）。
-- 口径：source=manual（人工维护，不受 term.manual.review 约束）、enabled=1、doc_id=NULL。
-- ============================================================

USE `guide`;

INSERT IGNORE INTO `medical_term` (`id`, `term`, `type`, `source`, `doc_id`, `enabled`, `deleted`) VALUES
    (MD5(CONCAT('medical-term-seed:part:', '上肢')), '上肢', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '上腹')), '上腹', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '下肢')), '下肢', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '下腹')), '下腹', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '关节')), '关节', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '咽喉')), '咽喉', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '喉咙')), '喉咙', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '头部')), '头部', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '肚子')), '肚子', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '胃部')), '胃部', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '背部')), '背部', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '胸口')), '胸口', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '胸部')), '胸部', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '腰椎')), '腰椎', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '腰背')), '腰背', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '腰部')), '腰部', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '腹部')), '腹部', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '膝盖')), '膝盖', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '颈椎')), '颈椎', 'part', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:part:', '颈部')), '颈部', 'part', 'manual', NULL, 1, 0);

INSERT IGNORE INTO `medical_term` (`id`, `term`, `type`, `source`, `doc_id`, `enabled`, `deleted`) VALUES
    (MD5(CONCAT('medical-term-seed:symptom:', '上腹痛')), '上腹痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '乏力')), '乏力', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '便秘')), '便秘', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '便血')), '便血', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '关节痛')), '关节痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '出汗')), '出汗', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '反酸')), '反酸', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '发烧')), '发烧', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '发热')), '发热', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '听力下降')), '听力下降', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '呕吐')), '呕吐', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '咯血')), '咯血', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '咳嗽')), '咳嗽', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '咳痰')), '咳痰', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '咽痒')), '咽痒', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '咽痛')), '咽痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '喘息')), '喘息', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '嗳气')), '嗳气', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '失眠')), '失眠', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '头疼')), '头疼', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '头痛')), '头痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '尿急')), '尿急', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '尿痛')), '尿痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '尿频')), '尿频', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '心律不齐')), '心律不齐', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '心悸')), '心悸', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '心慌')), '心慌', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '恶心')), '恶心', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '放射痛')), '放射痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '无力')), '无力', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '晕厥')), '晕厥', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '晨僵')), '晨僵', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '月经异常')), '月经异常', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '气促')), '气促', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '气短')), '气短', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '流涕')), '流涕', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '消瘦')), '消瘦', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '烧心')), '烧心', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '疼痛')), '疼痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '痛经')), '痛经', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '眩晕')), '眩晕', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '耳鸣')), '耳鸣', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '肿痛')), '肿痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '胃痛')), '胃痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '胸痛')), '胸痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '胸闷')), '胸闷', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '腰疼')), '腰疼', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '腰痛')), '腰痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '腹泻')), '腹泻', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '腹痛')), '腹痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '腹胀')), '腹胀', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '血尿')), '血尿', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '颈肩痛')), '颈肩痛', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '麻木')), '麻木', 'symptom', 'manual', NULL, 1, 0),
    (MD5(CONCAT('medical-term-seed:symptom:', '鼻塞')), '鼻塞', 'symptom', 'manual', NULL, 1, 0);
