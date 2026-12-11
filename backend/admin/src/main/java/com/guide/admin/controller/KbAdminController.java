package com.guide.admin.controller;

import com.guide.admin.dto.KbAdminDTO;
import com.guide.admin.service.KbAdminService;
import com.guide.auth.dto.SysConfigAdminDTO;
import com.guide.auth.service.SysConfigAdminService;
import com.guide.common.api.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 管理端知识库接口（链路 B 上传流水线，仅 ROLE_ADMIN）。
 *
 * <p>接口形状跟着**上传的校验边界**走：判定权在后端——扩展名白名单、文件大小、
 * "该文档是不是正在处理中"都在服务端判，前端只做即时提示。
 *
 * <p>**没有"批量上传"这个接口形态**：一次请求只处理一个文件，多个文件由前端循环发起。
 * 这样每个文件有独立的事务边界、独立的 taskId、独立的失败，**部分成功不需要任何额外设计**
 * （传 10 个挂 3 个，用户看到 3 条错误 + 7 条正常记录）。把"批量"塞进一个请求，
 * 等于让后端承担"部分成功"这个新状态空间，再让管理端表达一遍。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/kb")
@RequiredArgsConstructor
public class KbAdminController {

    private final KbAdminService kbAdminService;
    private final SysConfigAdminService sysConfigAdminService;

    /** 上传文档并开始入库（同步落 MinIO，异步入库；返回 taskId 供前端轮询进度） */
    @PostMapping("/docs")
    public Result<KbAdminDTO.IngestVO> upload(@RequestParam("file") MultipartFile file,
                                              @RequestParam("deptId") String deptId,
                                              @RequestParam(value = "title", required = false) String title) {
        return Result.ok(kbAdminService.upload(file, deptId, title));
    }

    /** 文档分页列表（含最近一次运行的阶段与真实进度量） */
    @GetMapping("/docs")
    public Result<KbAdminDTO.PageVO<KbAdminDTO.DocVO>> docs(@RequestParam(defaultValue = "1") long page,
                                                            @RequestParam(defaultValue = "10") long size,
                                                            @RequestParam(required = false) String deptId,
                                                            @RequestParam(required = false) String status,
                                                            @RequestParam(required = false) String keyword) {
        return Result.ok(kbAdminService.page(deptId, status, keyword, page, size));
    }

    /** 单次运行的进度（前端上传后按 taskId 轮询） */
    @GetMapping("/tasks/{taskId}")
    public Result<KbAdminDTO.TaskVO> task(@PathVariable String taskId) {
        return Result.ok(kbAdminService.task(taskId));
    }

    /** 查看切片（分页；页码与每页条数同文档列表口径） */
    @GetMapping("/docs/{docId}/chunks")
    public Result<KbAdminDTO.PageVO<KbAdminDTO.ChunkVO>> chunks(@PathVariable String docId,
                                                               @RequestParam(defaultValue = "1") long page,
                                                               @RequestParam(defaultValue = "10") long size) {
        return Result.ok(kbAdminService.chunks(docId, page, size));
    }

    /** 按父块分页查看切片分组（含父块正文与下属完整有序子块） */
    @GetMapping("/docs/{docId}/parent-blocks")
    public Result<KbAdminDTO.PageVO<KbAdminDTO.ParentBlockVO>> parentBlocks(@PathVariable String docId,
                                                                            @RequestParam(defaultValue = "1") long page,
                                                                            @RequestParam(defaultValue = "10") long size) {
        return Result.ok(kbAdminService.parentBlocks(docId, page, size));
    }

    /** 重新处理（先删旧切片再重建，用 MinIO 里的原文件） */
    @PostMapping("/docs/{docId}/reprocess")
    public Result<KbAdminDTO.IngestVO> reprocess(@PathVariable String docId) {
        return Result.ok(kbAdminService.reprocess(docId));
    }

    /** 删除文档（先终止在飞任务，再走删除补偿） */
    @DeleteMapping("/docs/{docId}")
    public Result<Void> delete(@PathVariable String docId) {
        kbAdminService.delete(docId);
        return Result.ok();
    }

    /** 科室蓝本（科室 tab 与上传表单共用；含停用科室，停用只在导诊入口生效） */
    @GetMapping("/depts")
    public Result<List<KbAdminDTO.DeptVO>> depts() {
        return Result.ok(kbAdminService.depts());
    }

    /** 编辑科室蓝本：改名 / 位置 / 简介 / 启停（科室名全库唯一，模型按名字回填科室实体） */
    /** 新增科室蓝本（此前只有编辑）：新建即出现在挂号页与模型候选清单，启停随时可改 */
    @PostMapping("/depts")
    public Result<Void> createDept(@Valid @RequestBody KbAdminDTO.DeptUpdateReq request) {
        kbAdminService.createDept(request);
        return Result.ok();
    }

    @PutMapping("/depts/{deptId}")
    public Result<Void> updateDept(@PathVariable String deptId,
                                   @Valid @RequestBody KbAdminDTO.DeptUpdateReq request) {
        kbAdminService.updateDept(deptId, request);
        return Result.ok();
    }

    /** 术语白名单（含停用；enabled 不传即全部；source = llm_extract / manual，不传即全部来源） */
    @GetMapping("/terms")
    public Result<KbAdminDTO.PageVO<KbAdminDTO.TermVO>> terms(@RequestParam(defaultValue = "1") long page,
                                                              @RequestParam(defaultValue = "10") long size,
                                                              @RequestParam(required = false) String keyword,
                                                              @RequestParam(required = false) Boolean enabled,
                                                              @RequestParam(required = false) String source) {
        return Result.ok(kbAdminService.terms(keyword, enabled, source, page, size));
    }

    /**
     * 批量启用待确认术语（模型抽取且未生效）；body {@code { ids: [] }}，上限 500。
     * 返回**实际**启用条数——前端拿它做 toast，而不是回显请求条数（人工词会被跳过）。
     */
    @PostMapping("/terms/batch-enable")
    public Result<Integer> batchEnableTerms(@RequestBody(required = false) KbAdminDTO.TermBatchEnableReq req) {
        return Result.ok(kbAdminService.batchEnable(req == null ? null : req.getIds()));
    }

    /** 新增术语：默认人工维护、立即生效（领域规则在 kb，含物理判重与复活） */
    @PostMapping("/terms")
    public Result<KbAdminDTO.TermVO> createTerm(@Valid @RequestBody KbAdminDTO.TermReq request) {
        return Result.ok(kbAdminService.createTerm(request));
    }

    /** 编辑术语：只改词面与类型；来源与启停状态保持原值（领域规则在 kb） */
    @PutMapping("/terms/{termId}")
    public Result<KbAdminDTO.TermVO> updateTerm(@PathVariable String termId,
                                                @Valid @RequestBody KbAdminDTO.TermReq request) {
        return Result.ok(kbAdminService.updateTerm(termId, request));
    }

    /** 启用/停用术语：立即刷新内存白名单（chat 入口的防误杀闸门） */
    @PostMapping("/terms/{termId}/toggle")
    public Result<KbAdminDTO.TermVO> toggleTerm(@PathVariable String termId) {
        return Result.ok(kbAdminService.toggleTerm(termId));
    }

    /** 删除术语：逻辑删除，同词新增即恢复（领域规则在 kb） */
    @DeleteMapping("/terms/{termId}")
    public Result<Void> deleteTerm(@PathVariable String termId) {
        kbAdminService.deleteTerm(termId);
        return Result.ok();
    }

    /**
     * 知识库页参数（KB 组）：切分参数 + **术语人工审核开关**。
     *
     * <p>与敏感词页「处置规则与词库同页」同一判据：审核开关决定"抽出的词要不要我确认"，
     * 而待确认列表就在本页——把它留在 LLM 配置页，等于让管理员在两个不相关的页面之间来回找。
     * 形状照抄 {@code SensitiveWordAdminController} 的那组，不另造 DTO。
     */
    @GetMapping("/params")
    public Result<List<SysConfigAdminDTO.ParamVO>> params() {
        return Result.ok(sysConfigAdminService.listParams(SysConfigAdminService.ParamGroup.KB));
    }

    /** 批量保存知识库页参数：按白名单类型校验，任一项不合法整批不生效 */
    @PutMapping("/params")
    public Result<Void> saveParams(@Valid @RequestBody SysConfigAdminDTO.ParamUpdate update) {
        sysConfigAdminService.updateParams(update.getItems());
        return Result.ok();
    }
}
