package com.guide.async.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.async.entity.IngestTask;
import com.guide.async.enums.IngestStage;
import com.guide.async.enums.IngestStatus;
import com.guide.async.mapper.IngestTaskMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.enums.DocFailType;
import com.guide.kb.service.KbDocService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 入库任务表（`ingest_task`）：**每一次运行**的记录（首次 + 历次重新入库）。
 * 与 `kb_doc`（文档的当前态，一个文档一行）是两件事，不要合并——
 * 合并会让重试覆盖掉上一次的失败原因，"重试过几次、上次为什么失败"就再也答不上来。
 *
 * <p>表担着四件事：**阶段**（parse/split/embed 在向量表里是零行，只有它能表示）、
 * **进度计数**、**失败留痕**、**异步句柄**（上传接口不等解析完，把 taskId 交前端轮询）。
 *
 * <p>进度计数按阶段复用 `total` / `done`：parse 阶段 `total=100 / done=processing`
 * （外部服务给的真百分比），embed 阶段 `total=切片数 / done=已写入数`；
 * split 阶段没有进度——**切出多少片是切分的结果，解析阶段不可能知道**，
 * 任何形如「15 / 38 · 解析中」的显示都是编出来的。
 */
@Service
@RequiredArgsConstructor
public class IngestTaskService {

    /** parse 阶段的进度是 0–100 的百分比（外部服务的 processing 就是这个量纲） */
    private static final int PARSE_PROGRESS_TOTAL = 100;

    private final IngestTaskMapper taskMapper;
    private final KbDocService kbDocService;

    /** 以文档行为互斥点。锁内检查和建任务，提交后才允许清理旧切片或投递线程池。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public IngestTask create(String docId) {
        KbDoc doc = kbDocService.lock(docId);
        if (doc == null) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND);
        }
        if (!kbDocService.hasSourceFile(doc)) {
            throw new BizException(ErrorCode.DOC_HAS_NO_SOURCE);
        }
        if (taskMapper.selectCount(Wrappers.<IngestTask>lambdaQuery()
                .eq(IngestTask::getDocId, docId)
                .eq(IngestTask::getStatus, IngestStatus.RUNNING)) > 0) {
            throw new BizException(ErrorCode.DOC_INGESTING);
        }
        IngestTask task = new IngestTask();
        task.setDocId(docId);
        task.setStage(IngestStage.PARSE);
        task.setStatus(IngestStatus.RUNNING);
        task.setTotal(PARSE_PROGRESS_TOTAL);
        // 初始置空表示尚未向外部解析服务发起过首轮查询，与真实返回的 0% 区分
        task.setDone(null);
        taskMapper.insert(task);
        kbDocService.markParsing(docId);
        return task;
    }

    public IngestTask require(String taskId) {
        IngestTask task = taskId == null ? null : taskMapper.selectById(taskId);
        if (task == null) {
            throw new BizException(ErrorCode.INGEST_TASK_NOT_FOUND);
        }
        return task;
    }

    /** 清理只允许由本次运行执行，与删除、超时处理串行。 */
    @Transactional
    public void cleanPreviousChunks(IngestRun run) {
        lockActive(run, IngestStage.PARSE);
        kbDocService.deleteChunks(run.docId());
    }

    /** 模型调用可能耗时很长，在写父块和每批向量之前重新确认归属，锁保持到该批提交。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForBatch(IngestRun run) {
        lockActive(run, IngestStage.EMBED);
    }

    private void lockActive(IngestRun run, IngestStage expected) {
        if (kbDocService.lock(run.docId()) == null || taskMapper.selectOne(Wrappers.<IngestTask>lambdaQuery()
                .select(IngestTask::getId)
                .eq(IngestTask::getId, run.taskId())
                .eq(IngestTask::getDocId, run.docId())
                .eq(IngestTask::getStage, expected)
                .eq(IngestTask::getStatus, IngestStatus.RUNNING)
                .last("FOR UPDATE")) == null) {
            throw new RunStopped();
        }
    }

    /** 队列等待期间任务可能已被删除或判为中断，避免重复提交外部解析。 */
    public boolean active(IngestRun run, IngestStage expected) {
        IngestTask task = taskMapper.selectById(run.taskId());
        return task != null && run.docId().equals(task.getDocId())
                && task.getStage() == expected && task.getStatus() == IngestStatus.RUNNING;
    }

    /** 该文档最近一次运行（列表展示"正在做什么、上次为什么失败"读它） */
    public IngestTask latest(String docId) {
        List<IngestTask> tasks = taskMapper.selectList(Wrappers.<IngestTask>lambdaQuery()
                .eq(IngestTask::getDocId, docId)
                .orderByDesc(IngestTask::getCreatedAt, IngestTask::getId)
                .last("LIMIT 1"));
        return tasks.isEmpty() ? null : tasks.get(0);
    }

    /** 批量取最近一次运行（列表页按页取一次，不在循环里回表） */
    public List<IngestTask> listByDocs(List<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return List.of();
        }
        return taskMapper.selectList(Wrappers.<IngestTask>lambdaQuery()
                .in(IngestTask::getDocId, docIds)
                .orderByDesc(IngestTask::getCreatedAt, IngestTask::getId));
    }

    /**
     * 扫**所有**仍在跑的任务，最久没动的排前面。
     *
     * <p>刻意不按阶段分开查：`parse` 且**没有任务号**的任务（提交途中进程退出、或本地格式
     * 解析时退出）不在"可轮询"之列，但它同样卡着——只查 parse+jobId 的话，这类任务会永远停在
     * `running`：文档卡在「解析中」跑不完，又因为「同一文档同时最多一个 running 任务」
     * 而重跑被拒（5005），最后只能删了重传。**扫描与判定都要覆盖它**。
     *
     * <p>按 `updated_at` 升序：进度每写一次就刷新它，所以"最久没动"的正是最该被处理的，
     * 活跃任务自然沉到队尾，不会被一批新任务挤掉名额。
     */
    public List<IngestTask> listRunningTasks(int limit) {
        return taskMapper.selectList(Wrappers.<IngestTask>lambdaQuery()
                .eq(IngestTask::getStatus, IngestStatus.RUNNING)
                .orderByAsc(IngestTask::getUpdatedAt)
                .last("LIMIT " + Math.max(1, limit)));
    }

    // ---------- 阶段推进 ----------

    /** 每次写入都要匹配本次运行及当前阶段。即使百分比不变，也刷新上次轮询时间。 */
    private LambdaUpdateWrapper<IngestTask> running(IngestRun run, IngestStage expected) {
        return Wrappers.<IngestTask>lambdaUpdate()
                .eq(IngestTask::getId, run.taskId())
                .eq(IngestTask::getDocId, run.docId())
                .eq(IngestTask::getStatus, IngestStatus.RUNNING)
                .eq(IngestTask::getStage, expected)
                .setSql("updated_at = NOW()");
    }

    public boolean markSubmitted(IngestRun run, String externalJobId) {
        return taskMapper.update(null, running(run, IngestStage.PARSE)
                .isNull(IngestTask::getExternalJobId)
                .set(IngestTask::getExternalJobId, externalJobId)) > 0;
    }

    public void updateParseProgress(IngestRun run, int processing) {
        int done = Math.max(0, Math.min(PARSE_PROGRESS_TOTAL, processing));
        taskMapper.update(null, running(run, IngestStage.PARSE)
                .setSql("done = GREATEST(COALESCE(done, 0), {0})", done));
    }

    /** 仅首次完成 parse → split 的调用者投递第二段，同时清空解析百分比。 */
    public boolean moveToSplit(IngestRun run) {
        return taskMapper.update(null, running(run, IngestStage.PARSE)
                .set(IngestTask::getStage, IngestStage.SPLIT)
                .set(IngestTask::getTotal, null)
                .set(IngestTask::getDone, null)) > 0;
    }

    @Transactional
    public void startEmbed(IngestRun run, int total) {
        if (kbDocService.lock(run.docId()) == null || taskMapper.update(null, running(run, IngestStage.SPLIT)
                .set(IngestTask::getStage, IngestStage.EMBED)
                .set(IngestTask::getTotal, total)
                .set(IngestTask::getDone, 0)) == 0) {
            throw new RunStopped();
        }
        kbDocService.markChunkProgress(run.docId(), total, 0);
    }

    @Transactional
    public void updateEmbedProgress(IngestRun run, int total, int done) {
        if (kbDocService.lock(run.docId()) == null || taskMapper.update(null, running(run, IngestStage.EMBED)
                .eq(IngestTask::getTotal, total)
                .lt(IngestTask::getDone, done)
                .set(IngestTask::getDone, done)) == 0) {
            throw new RunStopped();
        }
        kbDocService.markChunkProgress(run.docId(), total, done);
    }

    @Transactional
    public boolean success(IngestRun run, int total) {
        if (kbDocService.lock(run.docId()) == null || taskMapper.update(null, running(run, IngestStage.EMBED)
                .eq(IngestTask::getTotal, total)
                .eq(IngestTask::getDone, total)
                .set(IngestTask::getStage, IngestStage.DONE)
                .set(IngestTask::getStatus, IngestStatus.SUCCESS)
                .set(IngestTask::getError, null)) == 0) {
            return false;
        }
        kbDocService.markDone(run.docId(), total);
        return true;
    }

    @Transactional
    public boolean fail(IngestRun run, IngestStage expected, String reason, DocFailType type) {
        return finishFailure(run, running(run, expected), reason, type);
    }

    /** 扫描得到的对象可能已过时。外部解析按总耗时，其余阶段按最后活动时间再判一次。 */
    @Transactional
    public boolean timeout(IngestTask observed, LocalDateTime cutoff, String reason) {
        IngestRun run = IngestRun.of(observed);
        var condition = running(run, observed.getStage());
        if (observed.getStage() == IngestStage.PARSE && StringUtils.hasText(observed.getExternalJobId())) {
            condition.eq(IngestTask::getExternalJobId, observed.getExternalJobId())
                    .lt(IngestTask::getCreatedAt, cutoff);
        } else {
            condition.lt(IngestTask::getUpdatedAt, cutoff);
        }
        return finishFailure(run, condition, reason, DocFailType.RETRYABLE);
    }

    private boolean finishFailure(IngestRun run, LambdaUpdateWrapper<IngestTask> condition,
                                  String reason, DocFailType type) {
        KbDoc doc = kbDocService.lock(run.docId());
        if (taskMapper.update(null, condition.set(IngestTask::getStatus, IngestStatus.FAILED)
                .set(IngestTask::getError, reason)) == 0) {
            return false;
        }
        if (doc != null) {
            kbDocService.markFailed(run.docId(), reason, type);
        }
        return true;
    }

    /** 删除文档的事务已锁住文档行。只终止仍在运行的任务，保留全部历史终态。 */
    public int terminateRunning(String docId, String reason) {
        return taskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                .eq(IngestTask::getDocId, docId)
                .eq(IngestTask::getStatus, IngestStatus.RUNNING)
                .set(IngestTask::getStatus, IngestStatus.FAILED)
                .set(IngestTask::getError, reason)
                .setSql("updated_at = NOW()"));
    }

    /** 正常的并发退出信号。此前的终态和失败原因由赢得更新的事务负责。 */
    static final class RunStopped extends RuntimeException {}

    /** 超时判定的时间点（早于它说明这份任务已经等太久了） */
    public static LocalDateTime staleBefore(int minutes) {
        return LocalDateTime.now().minus(Duration.ofMinutes(Math.max(1, minutes)));
    }
}
