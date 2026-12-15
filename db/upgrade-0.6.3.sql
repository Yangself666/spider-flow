-- 从 0.6.2 升级，保留历史任务的原始结束时间
ALTER TABLE `sp_task` ADD COLUMN `result_status` varchar(16) DEFAULT NULL COMMENT '任务结果 success 成功 failed 失败 stopped 手动停止';
