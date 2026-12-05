-- 清理不再使用的三触点埋点表（2026-12-05，可重复执行）
-- 对话内代挂跳过挂号页直接写 guide_record，挂号与采纳事实完全由 guide_record 承载；
-- 本脚本仅删除 track_event，完整保留 filter_log（敏感词命中与累计禁言日志）。

USE `guide`;

DROP TABLE IF EXISTS `track_event`;
