package com.guide.async.service;

import com.guide.async.entity.IngestTask;

/** 跨线程只传本次任务与所属文档的标识，避免把扫描时的旧状态一起写回。 */
public record IngestRun(String taskId, String docId) {

    static IngestRun of(IngestTask task) {
        return new IngestRun(task.getId(), task.getDocId());
    }
}
