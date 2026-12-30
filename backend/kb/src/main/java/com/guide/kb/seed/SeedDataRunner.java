package com.guide.kb.seed;

import com.guide.common.util.EsChunkUtil;
import com.guide.kb.dto.ChunkInput;
import com.guide.kb.entity.Dept;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.enums.DocStatus;
import com.guide.kb.mapper.DeptMapper;
import com.guide.kb.mapper.KbDocMapper;
import com.guide.kb.service.ChunkIndexService;
import com.guide.kb.service.DeptService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.util.ArrayList;
import java.util.List;

/**
 * 种子数据装载（开发/演示夹具，需显式开启 {@code guide.seed.enabled=true}）。
 *
 * <p>幂等判据是**逐科室按名判存在**（{@link com.guide.kb.service.DeptService#findByName}），
 * 不是"科室表非空即跳过"：后者在已有数据的库上会整体跳过，往 {@code SeedCorpus.DEPTS}
 * 里新增的科室永远装不进去。已存在的科室**跳过**（不改它的位置/简介/启停——那属于运营动作），
 * 缺失的科室**补建**，于是无论库处在什么状态，重启后都能收敛到目标科室集合。
 * 走 kb 唯一写入口，直写 MySQL 事实 + pgvector 向量 + ES 全文，
 * 与链路 B 上传流水线共用同一套写入代码（差的是解析/切分与异步编排）。
 *
 * <p>种子**只装科室语料**。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "guide.seed.enabled", havingValue = "true")
public class SeedDataRunner implements ApplicationRunner {

    private final DeptMapper deptMapper;
    private final KbDocMapper kbDocMapper;
    private final ChunkIndexService chunkIndexService;
    private final EsChunkUtil esChunkUtil;
    private final DeptService deptService;
    private final TransactionOperations transactions;

    @Override
    public void run(ApplicationArguments args) {
        long start = System.currentTimeMillis();
        List<String> created = new ArrayList<>();
        boolean indexEnsured = false;

        for (SeedCorpus.SeedDept seedDept : SeedCorpus.DEPTS) {
            // 逐科室判存在：已存在的不动（它是运营资产，不归种子管），只补缺失的
            if (deptService.findByName(seedDept.name()) != null) {
                continue;
            }
            if (!indexEnsured) {
                // 幂等（存在即跳过）；只在真要写切片时才碰 ES——全部已齐备时不引入新的失败点
                esChunkUtil.ensureIndex();
                indexEnsured = true;
            }
            // 按科室提交。切片失败时连同新科室和文档回滚，否则下次启动会按科室名跳过补建。
            transactions.executeWithoutResult(status -> insertDept(seedDept));
            created.add(seedDept.name());
        }

        if (created.isEmpty()) {
            log.info("科室蓝本已齐备，无需补建");
        } else {
            log.info("科室蓝本补建完成：{}，耗时 {} ms", created, System.currentTimeMillis() - start);
        }
    }

    /** 建科室蓝本 + 对应知识文档；切片为空时文档仍建（chunk_total=0 的「语料待上传」中间态） */
    private void insertDept(SeedCorpus.SeedDept seedDept) {
        Dept dept = new Dept();
        dept.setName(seedDept.name());
        dept.setEnabled(1);
        dept.setLocation(seedDept.location());
        dept.setIntro(seedDept.intro());
        deptMapper.insert(dept);

        KbDoc doc = new KbDoc();
        doc.setDeptId(dept.getId());
        doc.setTitle(seedDept.name() + " · 科室知识蓝本");
        doc.setFileUrl("seed://" + dept.getName());
        doc.setStatus(DocStatus.DONE);
        doc.setChunkTotal(seedDept.chunks().size());
        doc.setChunkDone(seedDept.chunks().size());
        kbDocMapper.insert(doc);

        List<ChunkInput> inputs = new ArrayList<>();
        for (int i = 0; i < seedDept.chunks().size(); i++) {
            SeedCorpus.SeedChunk chunk = seedDept.chunks().get(i);
            inputs.add(new ChunkInput(chunk.title(), chunk.content(), i + 1));
        }
        chunkIndexService.indexChunks(doc.getId(), dept.getId(), inputs);
        log.info("科室语料入库：{}（{} 条切片）", dept.getName(), inputs.size());
    }
}
