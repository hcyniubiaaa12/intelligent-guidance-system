<template>
  <section class="a-panel">
    <div class="a-tabs" style="margin-bottom: 16px">
      <button
        v-for="t in tabs"
        :key="t.key"
        class="a-tab"
        :class="{ 'a-tab--on': tab === t.key }"
        @click="switchTab(t.key)"
      >
        {{ t.label }}
      </button>
      <button class="a-btn" style="margin-left: auto; align-self: center" @click="openUpload">
        上传文档
      </button>
    </div>

    <!-- ============ 科室蓝本 ============ -->
    <template v-if="tab === 'dept'">
      <div class="kb-toolbar">
        <span class="a-panel__hint">共 {{ depts.length }} 个科室</span>
        <button class="a-btn a-btn--ghost" style="margin-left: auto" @click="loadDepts">刷新</button>
        <button class="a-btn" @click="openDeptCreate">新增科室</button>
      </div>
      <el-table v-loading="deptLoading" :data="deptRows" empty-text="暂无科室">
        <el-table-column prop="name" label="科室" min-width="140" />
        <el-table-column prop="location" label="位置" min-width="150">
          <template #default="{ row }">{{ row.location || '—' }}</template>
        </el-table-column>
        <el-table-column label="切片数" width="90">
          <template #default="{ row }">
            <span :title="`${row.docCount} 份文档`">{{ row.chunkCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" effect="plain" size="small">
              {{ row.enabled ? '启用中' : '已停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="170">
          <template #default="{ row }">
            <el-button link size="small" @click="openDeptEdit(row)">编辑</el-button>
            <el-button link size="small" @click="toggleDept(row)">
              {{ row.enabled ? '停用' : '启用' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <!-- 科室是**全量拉取**（上传表单与筛选下拉都要用整份列表），所以这里只做前端分页 -->
      <el-pagination
        v-model:current-page="deptPage.current"
        :page-size="deptPage.size"
        :page-sizes="PAGE_SIZES"
        :total="depts.length"
        :layout="PAGE_LAYOUT"
        background
        @size-change="onDeptSize"
      />
    </template>

    <!-- ============ 文档入库 ============ -->
    <template v-else-if="tab === 'doc'">
      <!-- 切分参数条：默认折叠为摘要，按需展开两栏表单调整 -->
      <div class="a-strip">
        <span class="a-strip__title">切分参数</span>
        <span class="a-strip__desc">{{ splitSummary }}</span>
        <div class="a-strip__ops">
          <button class="a-btn a-btn--soft a-btn--sm" @click="splitOpen = !splitOpen">
            {{ splitOpen ? '收起参数' : '调整参数' }}
          </button>
        </div>
      </div>
      <div v-if="splitOpen" class="kb-split-body">
        <div v-if="splitLoading" class="a-empty">加载中…</div>
        <div v-else-if="!splitParams.length" class="a-empty">参数加载失败，将使用默认值</div>
        <template v-else>
          <div class="a-form-grid">
            <div v-for="p in splitParams" :key="p.key" class="a-field">
              <div class="a-field__label-row">
                <label class="a-field__label">{{ p.label }}</label>
                <el-tooltip v-if="paramTip(p)" :content="paramTip(p)" placement="top">
                  <el-icon class="a-help"><QuestionFilled /></el-icon>
                </el-tooltip>
              </div>
              <input v-model="p.value" class="a-field__input" type="number" :step="1" />
              <div v-if="paramConstraint(p)" class="a-field__hint">{{ paramConstraint(p) }}</div>
            </div>
          </div>
          <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 10px">
            <button class="a-btn a-btn--sm" :disabled="splitSaving" @click="saveSplitParams">
              {{ splitSaving ? '保存中…' : '保存参数' }}
            </button>
            <button class="a-btn a-btn--ghost a-btn--sm" @click="splitOpen = false">收起</button>
            <span class="a-panel__hint">仅对新上传文档生效（目标 ≤ 上限 ≤ 模型触发；父块上限 400–2000）</span>
          </div>
        </template>
      </div>
      <!-- 入库术语提取开关：允许按需跳过模型抽词以缩短文档入库耗时 -->
      <div class="a-strip">
        <span class="a-strip__title">术语提取</span>
        <span class="a-strip__desc">
          <template v-if="termExtractLoading">加载中…</template>
          <template v-else-if="!termExtractRule">开关加载失败</template>
          <template v-else>
            {{ termExtractRule.value === 'true'
              ? '文档切分完成时自动提取医学术语（开启后入库耗时较长）'
              : '已关闭，新入库或重新处理的文档将跳过术语提取以加快入库' }}
          </template>
        </span>
        <div v-if="termExtractRule" class="a-strip__ops">
          <el-switch
            :model-value="termExtractRule.value === 'true'"
            :loading="termExtractSaving"
            inline-prompt
            active-text="开启"
            inactive-text="关闭"
            @change="toggleTermExtract"
          />
        </div>
      </div>
      <!-- 父子块切分开关：控制新入库文档是否按标题小节与父块上限聚合成完整上下文 -->
      <div class="a-strip">
        <span class="a-strip__title">父子块切分</span>
        <span class="a-strip__desc">
          <template v-if="parentRuleLoading">加载中…</template>
          <template v-else-if="!parentRule">开关加载失败</template>
          <template v-else>
            {{ parentRule.value === 'true'
              ? '新入库文档按小节聚合父块，保留跨页表格与上下文完整语义'
              : '已关闭，新入库或重新处理的文档仅生成平铺切片' }}
          </template>
        </span>
        <div v-if="parentRule" class="a-strip__ops">
          <el-switch
            :model-value="parentRule.value === 'true'"
            :loading="parentRuleSaving"
            inline-prompt
            active-text="开启"
            inactive-text="关闭"
            @change="toggleParentRule"
          />
        </div>
      </div>

      <div class="kb-toolbar">
        <el-select
          v-model="docQuery.deptId"
          clearable
          placeholder="全部科室"
          style="width: 168px"
          @change="searchDocs"
        >
          <el-option v-for="d in depts" :key="d.id" :label="d.name" :value="d.id" />
        </el-select>
        <el-select
          v-model="docQuery.status"
          clearable
          placeholder="全部状态"
          style="width: 130px"
          @change="searchDocs"
        >
          <el-option label="解析中" value="parsing" />
          <el-option label="已完成" value="done" />
          <el-option label="失败" value="failed" />
        </el-select>
        <el-input
          v-model="docQuery.keyword"
          placeholder="请输入文档标题"
          clearable
          style="width: 200px"
          @keyup.enter="searchDocs"
          @clear="searchDocs"
        />
        <button class="a-btn" @click="searchDocs">查询</button>
        <button class="a-btn a-btn--ghost" @click="resetDocQuery">重置</button>
        <span class="a-panel__hint" style="margin-left: auto">共 {{ docPage.total }} 份</span>
      </div>

      <el-table v-loading="docLoading" :data="docs" empty-text="暂无文档">
        <el-table-column prop="title" label="文档标题" min-width="200" show-overflow-tooltip />
        <el-table-column prop="deptName" label="所属科室" width="120" />
        <el-table-column label="入库进度" min-width="230">
          <template #default="{ row }">
            <!-- 进度按阶段显示真实量：解析的百分比来自外部服务、写入的计数来自后端。
                 两段耗时差着数量级，拼成一根 0–100% 的条必须拍一个分段比例，而它在任何一份
                 文档上都不会对——症状是"卡在 60% 不动"，人读成"卡死了"（详见前端设计方案-管理端 §3.8） -->
            <div
              v-if="progressOf(row).ratio !== null"
              class="a-progress"
              style="margin-bottom: 5px"
            >
              <div
                class="a-progress__fill"
                :class="progressOf(row).tone"
                :style="{ width: progressOf(row).ratio + '%' }"
              />
            </div>
            <span class="a-panel__hint" :class="{ 'kb-fail': row.status === 'failed' }">
              {{ progressOf(row).text }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <el-tag :type="statusTag(row).type" :effect="statusTag(row).effect" size="small">
              {{ statusTag(row).label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="上传时间" width="140">
          <template #default="{ row }">{{ fmtDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="210">
          <template #default="{ row }">
            <el-button link size="small" @click="openChunks(row)">查看切片</el-button>
            <el-button
              v-if="row.status === 'failed' && row.reprocessable"
              type="primary"
              link
              size="small"
              @click="onReprocess(row)"
            >
              重新处理
            </el-button>
            <el-button type="danger" link size="small" @click="onDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="docPage.current"
        :page-size="docPage.size"
        :page-sizes="PAGE_SIZES"
        :total="docPage.total"
        :layout="PAGE_LAYOUT"
        background
        @current-change="loadDocs"
        @size-change="onDocSize"
      />
    </template>

    <!-- ============ 术语白名单 ============ -->
    <template v-else>
      <!-- 审核开关：紧凑控制条，拨动即保存生效 -->
      <div class="a-strip">
        <span class="a-strip__title">术语审核</span>
        <span class="a-strip__desc">
          <template v-if="termRuleLoading">加载中…</template>
          <template v-else-if="!termRule">开关加载失败</template>
          <template v-else>
            {{ termRule.value === 'true' ? '新抽取术语需人工确认后生效' : '新抽取术语自动生效' }}
          </template>
        </span>
        <div v-if="termRule" class="a-strip__ops">
          <el-switch
            :model-value="termRule.value === 'true'"
            :loading="termRuleSaving"
            inline-prompt
            active-text="需确认"
            inactive-text="直通"
            @change="toggleTermRule"
          />
        </div>
      </div>

      <div class="kb-toolbar">
        <el-input
          v-model="termQuery.keyword"
          placeholder="请输入术语"
          clearable
          style="width: 180px"
          @keyup.enter="searchTerms"
          @clear="searchTerms"
        />
        <el-select
          v-model="termQuery.source"
          clearable
          placeholder="全部来源"
          style="width: 140px"
          @change="searchTerms"
        >
          <el-option label="模型抽取" value="llm_extract" />
          <el-option label="人工维护" value="manual" />
        </el-select>
        <el-select
          v-model="termQuery.enabled"
          clearable
          placeholder="全部状态"
          style="width: 130px"
          @change="searchTerms"
        >
          <el-option label="已生效" :value="true" />
          <el-option label="未生效" :value="false" />
        </el-select>
        <button class="a-btn" @click="searchTerms">查询</button>
        <span class="a-panel__hint" style="margin-left: auto">共 {{ termPage.total }} 条</span>
        <button class="a-btn" @click="openTermCreate">新增术语</button>
      </div>

      <!-- 有待确认术语时展示快捷处理条 -->
      <div v-if="termPendingCount > 0" class="kb-pending">
        <span class="a-panel__hint">
          有 <b>{{ termPendingCount }}</b> 条新抽取术语待确认
        </span>
        <div class="kb-pending__actions">
          <button
            class="a-btn a-btn--soft a-btn--sm"
            @click="filterPendingTerms"
          >
            只看待确认
          </button>
          <button
            class="a-btn a-btn--sm"
            :disabled="termBatchEnabling"
            @click="onBatchEnable"
          >
            {{ termBatchEnabling ? '启用中…' : '全部启用' }}
          </button>
        </div>
      </div>

      <el-table v-loading="termLoading" :data="terms" empty-text="暂无术语">
        <el-table-column prop="term" label="术语" min-width="160" />
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <el-tag effect="plain" size="small">{{ termTypeLabel(row.type) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="120">
          <template #default="{ row }">
            {{ row.source === 'llm_extract' ? '模型抽取' : '人工维护' }}
          </template>
        </el-table-column>
        <!-- 来源追溯：只记首次抽到该词的文档。文档删除后术语不跟着消失，这里显示「文档已删除」 -->
        <el-table-column label="来源文档" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <template v-if="row.source === 'llm_extract'">
              {{ row.docTitle || (row.docId ? '文档已删除' : '—') }}
            </template>
            <template v-else>—</template>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <!-- 两种"未生效"必须分开：同一列混着写，管理员会以为人工停用的词也能被一键启用 -->
            <el-tag v-if="row.enabled" type="success" effect="plain" size="small">已生效</el-tag>
            <el-tag v-else-if="row.source === 'llm_extract'" type="warning" effect="plain" size="small">
              待确认
            </el-tag>
            <!-- 默认类型映射到 --blue（wash 底蓝字）；不用 info——--el-color-info 未映射，会渲染成 EP 默认灰 -->
            <el-tag v-else effect="plain" size="small">已停用</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200">
          <template #default="{ row }">
            <el-button link size="small" @click="openTermEdit(row)">编辑</el-button>
            <el-button link size="small" @click="onToggleTerm(row)">
              {{ row.enabled ? '停用' : '确认启用' }}
            </el-button>
            <el-button type="danger" link size="small" @click="onDeleteTerm(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="termPage.current"
        :page-size="termPage.size"
        :page-sizes="PAGE_SIZES"
        :total="termPage.total"
        :layout="PAGE_LAYOUT"
        background
        @current-change="loadTerms"
        @size-change="onTermSize"
      />
    </template>

    <!-- 上传弹窗 -->
    <el-dialog v-model="uploadVisible" title="上传文档" width="500px">
      <el-form label-width="80px">
        <el-form-item label="所属科室">
          <el-select v-model="uploadForm.deptId" placeholder="选择科室" style="width: 100%">
            <el-option
              v-for="d in depts"
              :key="d.id"
              :label="d.enabled ? d.name : `${d.name}（已停用）`"
              :value="d.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="文档标题">
          <el-input v-model="uploadForm.title" placeholder="留空则用文件名" />
        </el-form-item>
        <el-form-item label="文件">
          <el-upload
            ref="uploadRef"
            class="a-upload"
            drag
            :auto-upload="false"
            :limit="1"
            :show-file-list="false"
            :accept="ACCEPT"
            :on-change="onFileChange"
            :on-exceed="onFileExceed"
          >
            <!-- 选中后文件卡片**画在拖拽框里**（不是下面另起一列）：
                 文件名超长省略号截断（全名看 title），点 ✕ 移除重选；
                 拖拽框本身仍可点击/拖入——limit=1 时走 onFileExceed 替换逻辑 -->
            <template v-if="uploadFile">
              <div class="a-upload__file" :title="uploadFile.name">
                <el-icon class="a-upload__file-icon"><document /></el-icon>
                <span class="a-upload__file-name">{{ uploadFile.name }}</span>
                <span class="a-upload__file-size">{{ uploadFileSize }}</span>
                <el-icon class="a-upload__file-remove" title="移除，重新选择" @click.stop="removeUploadFile"><close /></el-icon>
              </div>
              <div class="a-upload__swap">点击或拖入新文件替换</div>
            </template>
            <template v-else>
              <el-icon class="el-icon--upload"><upload-filled /></el-icon>
              <div class="el-upload__text">把文件拖到这里，或<em>点击选择</em></div>
            </template>
            <template #tip>
              <div class="el-upload__tip">
                支持 pdf / docx / png / txt / md / html，单文件不超过 50MB，提交后后台解析。
              </div>
            </template>
          </el-upload>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="uploading"
          :disabled="!uploadFile || !uploadForm.deptId"
          @click="submitUpload"
        >
          开始入库
        </el-button>
      </template>
    </el-dialog>

    <!-- 科室编辑弹窗 -->
    <el-dialog v-model="deptEditVisible" :title="deptForm.id ? '编辑科室' : '新增科室'" width="460px">
      <el-form label-width="80px">
        <el-form-item label="科室名">
          <!-- 下拉给常见科室，但**允许手输**（allow-create）：硬编码列表是快捷方式不是白名单，
               做成死列表将来加一个名单外的科室就得改前端 -->
          <el-select
            v-model="deptForm.name"
            filterable
            allow-create
            default-first-option
            placeholder="选择常见科室，或直接输入"
            style="width: 100%"
          >
            <el-option v-for="n in COMMON_DEPTS" :key="n" :label="n" :value="n" />
          </el-select>
        </el-form-item>
        <el-form-item label="位置">
          <el-select
            v-model="deptForm.location"
            filterable
            allow-create
            default-first-option
            clearable
            placeholder="选择常见位置，或直接输入（选填）"
            style="width: 100%"
          >
            <el-option v-for="n in COMMON_LOCATIONS" :key="n" :label="n" :value="n" />
          </el-select>
        </el-form-item>
        <el-form-item label="简介">
          <el-input v-model="deptForm.intro" type="textarea" :rows="3" placeholder="选填" />
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="deptForm.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <div class="a-field__hint">科室名不可重复；停用后不再向患者推荐。</div>
      <template #footer>
        <el-button @click="deptEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="deptSaving" @click="submitDept">保存</el-button>
      </template>
    </el-dialog>

    <!-- 术语弹窗（新增与编辑共用一份表单状态：标题按是否带 id 切换） -->
    <el-dialog v-model="termEditVisible" :title="termForm.id ? '编辑术语' : '新增术语'" width="420px">
      <el-form label-width="80px">
        <el-form-item label="术语">
          <el-input v-model="termForm.term" placeholder="2–20 个字，不含空格或换行" @keyup.enter="submitTerm" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="termForm.type" style="width: 100%">
            <el-option label="部位" value="part" />
            <el-option label="症状" value="symptom" />
          </el-select>
        </el-form-item>
      </el-form>
      <div v-if="!termForm.id" class="a-field__hint">
        新增后自动启用，同词可分属「部位」与「症状」。
      </div>
      <template #footer>
        <el-button @click="termEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="termSaving" @click="submitTerm">保存</el-button>
      </template>
    </el-dialog>

    <!-- 切片抽屉 -->
    <el-drawer v-model="chunksVisible" size="680px">
      <template #header>
        <div class="kb-drawer-hd">
          <span class="kb-drawer-hd__title" :title="chunksTitle">{{ chunksTitle }}</span>
          <div v-if="hasParentBlocks" class="kb-chunk__mode" role="group" aria-label="切片展示方式">
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkViewMode === 'parent' }"
              @click="setChunkViewMode('parent')"
            >按父块分组</button>
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkViewMode === 'flat' }"
              @click="setChunkViewMode('flat')"
            >平铺子块</button>
          </div>
          <div v-if="hasAnyTableInView" class="kb-chunk__mode" role="group" aria-label="本页表格切片默认展示方式">
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkTableMode === 'table' }"
              @click="setChunkTableMode('table')"
            >表格</button>
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkTableMode === 'raw' }"
              @click="setChunkTableMode('raw')"
            >原文</button>
          </div>
        </div>
      </template>
      <div v-if="drawerLoading" class="a-empty">加载中…</div>
      <template v-else-if="chunkViewMode === 'parent' && hasParentBlocks">
        <div v-if="!parentEntries.length" class="a-empty">
          {{ parentPage.total ? '本页没有父块' : '这份文档还没有父块' }}
        </div>
        <div v-else class="kb-chunks">
          <div v-for="pEntry in parentEntries" :key="pEntry.parent.id" class="kb-chunk kb-parent">
            <div class="kb-chunk__head">
              <span class="kb-chunk__seq">#P{{ pEntry.parent.seq }}</span>
              <span class="a-tag">父块</span>
              <span class="kb-chunk__title">{{ pEntry.parent.title || '（无标题）' }}</span>
              <span class="kb-chunk__no">
                共 {{ pEntry.parent.childCount ?? pEntry.children.length }} 个子块
              </span>
              <span class="a-panel__hint">{{ (pEntry.parent.content || '').length }} 字</span>
              <div
                v-if="pEntry.hasTable"
                class="kb-chunk__mode kb-chunk__mode--item"
                role="group"
                aria-label="切换本父块表格展示方式"
              >
                <button
                  type="button"
                  class="kb-chunk__mode-btn"
                  :class="{ 'is-on': effectiveChunkMode('parent:' + pEntry.parent.id) === 'table' }"
                  @click="setSingleChunkMode('parent:' + pEntry.parent.id, 'table')"
                >表格</button>
                <button
                  type="button"
                  class="kb-chunk__mode-btn"
                  :class="{ 'is-on': effectiveChunkMode('parent:' + pEntry.parent.id) === 'raw' }"
                  @click="setSingleChunkMode('parent:' + pEntry.parent.id, 'raw')"
                >原文</button>
              </div>
            </div>
            <KbChunkContent
              :content="pEntry.parent.content"
              :blocks="pEntry.blocks"
              :has-table="pEntry.hasTable"
              :mode="effectiveChunkMode('parent:' + pEntry.parent.id)"
            />
            <div v-if="pEntry.children.length" class="kb-parent__foot">
              <button
                type="button"
                class="kb-parent__toggle"
                @click="toggleParentChildren(pEntry.parent.id)"
              >
                {{ isParentExpanded(pEntry.parent.id) ? '收起' : '查看' }}下属子块（{{ pEntry.children.length }}）
              </button>
            </div>
            <div v-if="isParentExpanded(pEntry.parent.id) && pEntry.children.length" class="kb-parent__children">
              <div v-for="cEntry in pEntry.children" :key="cEntry.chunk.id" class="kb-chunk kb-chunk--child">
                <div class="kb-chunk__head">
                  <span class="kb-chunk__seq">#{{ cEntry.chunk.seq }}</span>
                  <span class="a-tag" :class="chunkTagClass(cEntry.chunk.chunkType)">
                    {{ chunkTypeText(cEntry.chunk.chunkType) }}
                  </span>
                  <span v-if="cEntry.chunk.noInSection" class="kb-chunk__no">
                    第 {{ cEntry.chunk.noInSection }} 块 / 共 {{ cEntry.chunk.sectionTotal }} 块
                  </span>
                  <span class="a-panel__hint">{{ (cEntry.chunk.content || '').length }} 字</span>
                  <div
                    v-if="cEntry.hasTable"
                    class="kb-chunk__mode kb-chunk__mode--item"
                    role="group"
                    aria-label="切换本子块表格展示方式"
                  >
                    <button
                      type="button"
                      class="kb-chunk__mode-btn"
                      :class="{ 'is-on': effectiveChunkMode(cEntry.chunk.id) === 'table' }"
                      @click="setSingleChunkMode(cEntry.chunk.id, 'table')"
                    >表格</button>
                    <button
                      type="button"
                      class="kb-chunk__mode-btn"
                      :class="{ 'is-on': effectiveChunkMode(cEntry.chunk.id) === 'raw' }"
                      @click="setSingleChunkMode(cEntry.chunk.id, 'raw')"
                    >原文</button>
                  </div>
                </div>
                <KbChunkContent
                  :content="cEntry.chunk.content"
                  :blocks="cEntry.blocks"
                  :has-table="cEntry.hasTable"
                  :mode="effectiveChunkMode(cEntry.chunk.id)"
                />
              </div>
            </div>
          </div>
        </div>
        <el-pagination
          v-if="parentPage.total > 0"
          v-model:current-page="parentPage.current"
          :page-size="parentPage.size"
          :page-sizes="PAGE_SIZES"
          :total="parentPage.total"
          :layout="PAGE_LAYOUT"
          background
          style="margin-top: 12px"
          @current-change="loadParentBlocks"
          @size-change="onParentSize"
        />
      </template>
      <template v-else>
        <div v-if="!chunkEntries.length" class="a-empty">
          {{ chunkPage.total ? '本页没有切片' : '这份文档还没有切片' }}
        </div>
        <div v-else class="kb-chunks">
          <div v-for="entry in chunkEntries" :key="entry.chunk.id" class="kb-chunk">
            <div class="kb-chunk__head">
              <span class="kb-chunk__seq">#{{ entry.chunk.seq }}</span>
              <span class="a-tag" :class="chunkTagClass(entry.chunk.chunkType)">
                {{ chunkTypeText(entry.chunk.chunkType) }}
              </span>
              <span class="kb-chunk__title">{{ entry.chunk.title || '（无标题）' }}</span>
              <!-- 本标题下第几块：只在正文片上有值（标题片是节名本身、表格片是整块语义单元，都不占号） -->
              <span v-if="entry.chunk.noInSection" class="kb-chunk__no">
                第 {{ entry.chunk.noInSection }} 块 / 共 {{ entry.chunk.sectionTotal }} 块
              </span>
              <span v-if="entry.chunk.parentSeq" class="kb-chunk__no">
                父块 #P{{ entry.chunk.parentSeq }}
              </span>
              <span v-if="!isTitleChunk(entry.chunk)" class="a-panel__hint">
                {{ (entry.chunk.content || '').length }} 字
              </span>
              <!-- 含表格内容的切片可随时在「解析表格」与「原文」间切换 -->
              <div v-if="entry.hasTable" class="kb-chunk__mode kb-chunk__mode--item" role="group" aria-label="切换本片表格展示方式">
                <button
                  type="button"
                  class="kb-chunk__mode-btn"
                  :class="{ 'is-on': effectiveChunkMode(entry.chunk.id) === 'table' }"
                  @click="setSingleChunkMode(entry.chunk.id, 'table')"
                >表格</button>
                <button
                  type="button"
                  class="kb-chunk__mode-btn"
                  :class="{ 'is-on': effectiveChunkMode(entry.chunk.id) === 'raw' }"
                  @click="setSingleChunkMode(entry.chunk.id, 'raw')"
                >原文</button>
              </div>
            </div>
            <!-- 标题片的正文与 title 列**是同一个字符串**，再渲染一遍 body 就是两行一模一样 -->
            <KbChunkContent
              v-if="!isTitleChunk(entry.chunk)"
              :content="entry.chunk.content"
              :blocks="entry.blocks"
              :has-table="entry.hasTable"
              :mode="effectiveChunkMode(entry.chunk.id)"
            />
          </div>
        </div>
        <!-- 分页在抽屉底部常驻：一份几百片的文档不该一屏全渲染出来（2026-10-14 起后端按页取） -->
        <el-pagination
          v-if="chunkPage.total > 0"
          v-model:current-page="chunkPage.current"
          :page-size="chunkPage.size"
          :page-sizes="PAGE_SIZES"
          :total="chunkPage.total"
          :layout="PAGE_LAYOUT"
          background
          style="margin-top: 12px"
          @current-change="loadChunks"
          @size-change="onChunkSize"
        />
      </template>
    </el-drawer>
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close, Document, QuestionFilled, UploadFilled } from '@element-plus/icons-vue'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import { paramTip, paramConstraint } from '../../utils/adminParamHelp'
import { parseChunkBlocks } from '../../utils/markdownTable'
import KbChunkContent from './KbChunkContent.vue'
import {
  pageKbDocs, uploadKbDoc, getKbChunks, getKbParentBlocks, reprocessKbDoc, deleteKbDoc,
  listKbDepts, updateKbDept, createKbDept, pageKbTerms, toggleKbTerm, createKbTerm,
  updateKbTerm, deleteKbTerm, batchEnableKbTerms, getKbParams, saveKbParams
} from '../../api/admin'

const route = useRoute()

const tabs = [
  { key: 'dept', label: '科室蓝本' },
  { key: 'doc', label: '文档入库' },
  { key: 'term', label: '术语白名单' }
]
const VALID_TABS = new Set(tabs.map((t) => t.key))
const tab = ref('doc')

function switchTab(t) {
  const next = VALID_TABS.has(t) ? t : 'doc'
  tab.value = next
  if (next === 'dept' && !depts.value.length) loadDepts()
  if (next === 'doc' && (!termExtractRule.value || !parentRule.value)) loadDocFlags()
  if (next === 'term') {
    loadTermRule()
    loadTerms()
  }
}

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

// 后端下发的是 ISO 本地时间，去 T 截到分钟即可，不引日期库
function fmtDateTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

// —— 科室（四个 tab 都要用：上传表单的选项、科室 tab 的行）——
const depts = ref([])
const deptLoading = ref(false)
const deptPage = reactive({ current: 1, size: 10 })
// 科室做**前端分页**：这份列表还要供上传表单与筛选下拉使用，只能是全量的，
// 后端 /kb/depts 因此不分页（科室本来就少）
const deptRows = computed(() =>
  depts.value.slice((deptPage.current - 1) * deptPage.size, deptPage.current * deptPage.size)
)
const deptEditVisible = ref(false)
const deptSaving = ref(false)
const deptForm = reactive({ id: '', name: '', location: '', intro: '', enabled: true })

// 新增/编辑科室的快捷选项：前端硬编码的常见值，配合 allow-create 仍可手输名单外的
const COMMON_DEPTS = [
  '心血管内科', '呼吸内科', '消化内科', '神经内科', '内分泌科', '肾内科',
  '普外科', '骨科', '泌尿外科', '皮肤科', '眼科', '耳鼻喉科',
  '口腔科', '妇科', '产科', '儿科', '急诊科', '肿瘤科',
  '感染科', '精神心理科', '康复医学科', '中医科'
]
const COMMON_LOCATIONS = [
  '门诊楼 1F 东区', '门诊楼 1F 西区', '门诊楼 2F 东区', '门诊楼 2F 西区',
  '门诊楼 3F 东区', '门诊楼 3F 西区', '门诊楼 4F 东区', '门诊楼 4F 西区',
  '急诊楼 1F', '医技楼 1F'
]

function onDeptSize(size) {
  deptPage.size = size
  deptPage.current = 1
}

async function loadDepts() {
  deptLoading.value = true
  try {
    depts.value = await listKbDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    deptLoading.value = false
  }
}

function openDeptEdit(row) {
  Object.assign(deptForm, {
    id: row.id,
    name: row.name,
    location: row.location || '',
    intro: row.intro || '',
    enabled: row.enabled === 1
  })
  deptEditVisible.value = true
}

/** 新增：空表单、默认启用；id 为空时 submitDept 走 create 分支 */
function openDeptCreate() {
  Object.assign(deptForm, { id: '', name: '', location: '', intro: '', enabled: true })
  deptEditVisible.value = true
}

async function submitDept() {
  deptSaving.value = true
  try {
    const payload = {
      name: deptForm.name,
      location: deptForm.location,
      intro: deptForm.intro,
      enabled: deptForm.enabled
    }
    if (deptForm.id) {
      await updateKbDept(deptForm.id, payload)
      deptEditVisible.value = false
      ElMessage.success('科室已保存')
    } else {
      await createKbDept(payload)
      deptEditVisible.value = false
      ElMessage.success(`已新增科室「${deptForm.name}」`)
      await loadDepts()
      // listAll 按 created_at 升序，新科室排在**最后一页**：翻过去让它露脸，否则像没创建上
      deptPage.current = Math.max(1, Math.ceil(depts.value.length / deptPage.size))
      return
    }
    await loadDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    deptSaving.value = false
  }
}

async function toggleDept(row) {
  const off = row.enabled === 1
  if (off) {
    try {
      await ElMessageBox.confirm(
        `停用「${row.name}」后将不再向患者推荐，已有文档和历史记录不受影响，可随时恢复。`,
        '停用科室',
        { confirmButtonText: '停用', cancelButtonText: '取消', type: 'warning' }
      )
    } catch (e) {
      return
    }
  }
  try {
    await updateKbDept(row.id, {
      name: row.name,
      location: row.location,
      intro: row.intro,
      enabled: !off
    })
    ElMessage.success(off ? `已停用 ${row.name}` : `已启用 ${row.name}`)
    await loadDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

// —— 文档入库 ——
const docs = ref([])
const docLoading = ref(false)
const docQuery = reactive({ deptId: '', status: '', keyword: '' })
const docPage = reactive({ current: 1, size: 10, total: 0 })
const uploadVisible = ref(false)
const uploading = ref(false)
const uploadRef = ref(null)
/** 当前选中的文件（el-upload 自己维护列表，这里只留"那一个"） */
const uploadFile = ref(null)
const uploadForm = reactive({ deptId: '', title: '' })
/** 与后端白名单一致（判定权在后端，这里只用于文件选择框的过滤） */
const ACCEPT = '.pdf,.docx,.png,.txt,.md,.html,.htm'
/** 与后端 multipart 上限一致；超了只提示，判定仍归后端 */
const MAX_BYTES = 50 * 1024 * 1024

// 有文档在跑就每 3s 刷一次列表（进度是后端算的，前端只看）；都停了就停表
let timer = null
let parsingIds = new Set()

function syncTimer() {
  const busy = docs.value.some((d) => d.status === 'parsing')
  if (busy && !timer) timer = setInterval(loadDocs, 3000)
  if (!busy && timer) {
    clearInterval(timer)
    timer = null
  }
}

/** 上一轮还在跑的文档这轮收敛了就提示一次（失败也提示，失败原因就在行上） */
function notifyFinished() {
  const nowParsing = new Set(docs.value.filter((d) => d.status === 'parsing').map((d) => d.id))
  for (const doc of docs.value) {
    if (parsingIds.has(doc.id) && !nowParsing.has(doc.id)) {
      if (doc.status === 'done') ElMessage.success(`《${doc.title}》入库完成，共 ${doc.chunkTotal} 片`)
      else if (doc.status === 'failed') ElMessage.error(`《${doc.title}》入库失败：${doc.failReason}`)
    }
  }
  parsingIds = nowParsing
}

async function loadDocs() {
  docLoading.value = true
  try {
    const data = await pageKbDocs({
      page: docPage.current,
      size: docPage.size,
      deptId: docQuery.deptId || undefined,
      status: docQuery.status || undefined,
      keyword: docQuery.keyword || undefined
    })
    docs.value = data.records || []
    docPage.total = data.total || 0
    notifyFinished()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    docLoading.value = false
    syncTimer()
  }
}

function searchDocs() {
  docPage.current = 1
  loadDocs()
}

/** 切换每页条数：回到第 1 页再拉一次 */
function onDocSize(size) {
  applySizeChange(docPage, size, loadDocs)
}

function resetDocQuery() {
  docQuery.deptId = ''
  docQuery.status = ''
  docQuery.keyword = ''
  searchDocs()
}

/**
 * 进度文案与进度条：**只显示真实知道的量**。
 * parse 阶段是外部服务给的真百分比；split 阶段没有任何数字（切出多少片是切分的结果）；
 * embed 阶段是自己的计数。ratio 为 null 就不画条——不画比画错强。
 */
function progressOf(row) {
  const task = row.task
  if (row.status === 'done') {
    return { text: `已完成 · ${row.chunkTotal || 0} 片`, ratio: 100, tone: 'a-progress__fill--ok' }
  }
  if (row.status === 'failed') {
    return { text: row.failReason || '入库失败', ratio: null, tone: 'a-progress__fill--warn' }
  }
  if (!task) {
    return { text: '排队中…', ratio: null }
  }
  if (task.stage === 'parse') {
    const pct = Math.max(0, Math.min(99, task.done || 0))
    return { text: `解析中 ${pct}%`, ratio: pct, tone: '' }
  }
  if (task.stage === 'split') {
    // 开启入库提取时，split 阶段包含切分与术语抽取；关闭提取时仅做文档切分
    return {
      text: termExtractRule.value?.value === 'false' ? '正在切分文档' : '正在切分与提取术语',
      ratio: null
    }
  }
  if (task.stage === 'embed') {
    const total = task.total || 0
    const done = task.done || 0
    return {
      text: `写入 ${done} / ${total}`,
      ratio: total ? Math.round((done / total) * 100) : null,
      tone: ''
    }
  }
  return { text: '处理中…', ratio: null }
}

function statusTag(row) {
  if (row.status === 'done') return { label: '已完成', type: 'success', effect: 'plain' }
  if (row.status === 'failed') return { label: '失败', type: 'danger', effect: 'plain' }
  return { label: '解析中', type: 'primary', effect: 'plain' }
}

function openUpload() {
  tab.value = 'doc'
  uploadForm.deptId = docQuery.deptId || (depts.value.find((d) => d.enabled === 1) || {}).id || ''
  uploadForm.title = ''
  uploadFile.value = null
  uploadRef.value?.clearFiles() // 上一次开窗选过的文件不能跟着留下来
  uploadVisible.value = true
}

function onFileChange(file) {
  uploadFile.value = file.raw || null
  if (file.size > MAX_BYTES) {
    ElMessage.warning(`文件大小 ${(file.size / 1024 / 1024).toFixed(1)}MB，超过 50MB 上限`)
  }
}

/** 选中文件的大小（画在拖拽框内的文件卡片上）；小于 1MB 用 KB，别显示成"0.0 MB" */
const uploadFileSize = computed(() => {
  const file = uploadFile.value
  if (!file) return ''
  const mb = file.size / 1024 / 1024
  return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(file.size / 1024))} KB`
})

/** 自己维护的移除（show-file-list 关了，el-upload 的 onRemove 不会再触发） */
function removeUploadFile() {
  uploadFile.value = null
  uploadRef.value?.clearFiles()
}

/** limit=1 时再选一个文件会被拦下，改成**替换**：选错文件后第一反应是重选，不是先删 */
function onFileExceed(files) {
  uploadRef.value.clearFiles()
  uploadRef.value.handleStart(files[0])
}

async function submitUpload() {
  if (!uploadForm.deptId) {
    ElMessage.warning('请选择所属科室')
    return
  }
  if (!uploadFile.value) {
    ElMessage.warning('请选择要上传的文件')
    return
  }
  uploading.value = true
  try {
    await uploadKbDoc(uploadFile.value, uploadForm.deptId, uploadForm.title)
    uploadVisible.value = false
    docPage.current = 1
    await loadDocs()
    ElMessage.success('已开始后台入库，请勿重复上传')
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    uploading.value = false
  }
}

async function onReprocess(row) {
  try {
    await ElMessageBox.confirm(
      '将清除原切片并重新解析，期间该文档暂不可检索。如需更换文件，请删除后重新上传。',
      '重新处理',
      { confirmButtonText: '重新处理', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  try {
    await reprocessKbDoc(row.id)
    ElMessage.success('已提交重新处理')
    await loadDocs()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onDelete(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除「${row.title}」？将一并清除原文件与切片数据，不可撤销。`,
      '删除文档',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  try {
    await deleteKbDoc(row.id)
    ElMessage.success('已删除')
    await loadDocs()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

// —— 查看切片 ——
const chunksVisible = ref(false)
const chunksLoading = ref(false)
const parentsLoading = ref(false)
const chunks = ref([])
const parentBlocks = ref([])
const hasParentBlocks = ref(false)
const chunkViewMode = ref('parent')
const expandedParentIds = ref({})
const chunksTitle = ref('切片')
/** 抽屉当前看的是哪份文档：翻页/切条数要带着它重新请求 */
const chunksDocId = ref('')
const chunkPage = reactive({ current: 1, size: 10, total: 0 })
const parentPage = reactive({ current: 1, size: 10, total: 0 })
/** 表格切片展示模式：默认解析渲染为可视化 table，支持切回原始 Markdown 文本核对 */
const chunkTableMode = ref('table')
const chunkViewOverrides = ref({})

const drawerLoading = computed(() =>
  chunkViewMode.value === 'parent' && hasParentBlocks.value ? parentsLoading.value : chunksLoading.value
)

function clearChunkOverrides() {
  chunkViewOverrides.value = {}
}

function setChunkTableMode(mode) {
  chunkTableMode.value = mode
  clearChunkOverrides()
}

function effectiveChunkMode(id) {
  return chunkViewOverrides.value[id] || chunkTableMode.value
}

function setSingleChunkMode(id, mode) {
  chunkViewOverrides.value = { ...chunkViewOverrides.value, [id]: mode }
}

function isParentExpanded(id) {
  return Boolean(expandedParentIds.value[id])
}

function toggleParentChildren(id) {
  expandedParentIds.value = { ...expandedParentIds.value, [id]: !expandedParentIds.value[id] }
}

function toRenderEntry(chunk) {
  const blocks = isTitleChunk(chunk) ? [] : parseChunkBlocks(chunk.content)
  const hasTable = blocks.some((b) => b.type === 'table')
  return { chunk, blocks, hasTable }
}

const chunkEntries = computed(() => chunks.value.map(toRenderEntry))

const parentEntries = computed(() =>
  parentBlocks.value.map((parent) => {
    const blocks = parseChunkBlocks(parent.content)
    const hasTable = blocks.some((b) => b.type === 'table')
    const children = (parent.children || []).map(toRenderEntry)
    return { parent, blocks, hasTable, children }
  })
)

const hasAnyTableInView = computed(() => {
  if (chunkViewMode.value === 'parent' && hasParentBlocks.value) {
    return parentEntries.value.some(
      (p) => p.hasTable || (isParentExpanded(p.parent.id) && p.children.some((c) => c.hasTable))
    )
  }
  return chunkEntries.value.some((entry) => entry.hasTable)
})

/** 片类型展示文案：后端给的是枚举编码值（小写），文案只在这里映射一次 */
const CHUNK_TYPE_TEXT = {
  title: '标题',
  text: '正文',
  table: '表格',
  figure: '图表',
  image: '图片',
  formula: '公式',
  code: '代码',
  header: '页眉',
  footer: '页脚',
  unknown: '未识别'
}
// 页眉 / 页脚 / 未识别是**正常不该出现**的类型（needHeaderFooter=false；unknown = 类型表没映射上）：
// 用醒目的珊瑚色 tag，看到即是信号——这比"靠肉眼看内容像不像页眉"可靠得多
const ANOMALY_TYPES = new Set(['header', 'footer', 'unknown'])

function chunkTypeText(type) {
  return CHUNK_TYPE_TEXT[type] || CHUNK_TYPE_TEXT.unknown
}

function chunkTagClass(type) {
  if (!type || type === 'title') return '' // 标题：默认蓝底
  if (type === 'table') return 'a-tag--ok'
  if (ANOMALY_TYPES.has(type)) return 'a-tag--warn'
  return 'a-tag--plain' // 正文 / 图片 / 公式 / 代码：安静的灰底
}

function isTitleChunk(c) {
  return (c.chunkType || '') === 'title'
}

async function loadChunks(pageNo = chunkPage.current) {
  chunksLoading.value = true
  clearChunkOverrides()
  try {
    const data = await getKbChunks(chunksDocId.value, pageNo, chunkPage.size)
    chunks.value = data.records || []
    chunkPage.total = data.total || 0
    chunkPage.current = pageNo
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    chunksLoading.value = false
  }
}

async function loadParentBlocks(pageNo = parentPage.current) {
  parentsLoading.value = true
  clearChunkOverrides()
  try {
    const data = await getKbParentBlocks(chunksDocId.value, pageNo, parentPage.size)
    parentBlocks.value = data.records || []
    parentPage.total = data.total || 0
    parentPage.current = pageNo
    return parentPage.total
  } catch (e) {
    ElMessage.error(errText(e))
    return 0
  } finally {
    parentsLoading.value = false
  }
}

function onChunkSize(size) {
  // 统一下沉到 utils/pager：先改 current 再请求，否则 el-pagination 会连发两次（见那里的注释）
  applySizeChange(chunkPage, size, () => loadChunks(1))
}

function onParentSize(size) {
  applySizeChange(parentPage, size, () => loadParentBlocks(1))
}

async function setChunkViewMode(mode) {
  chunkViewMode.value = mode
  if (mode === 'parent' && !parentBlocks.value.length) {
    await loadParentBlocks(1)
  } else if (mode === 'flat' && !chunks.value.length) {
    await loadChunks(1)
  }
}

async function openChunks(row) {
  chunksDocId.value = row.id
  chunksTitle.value = `${row.title} · 切片`
  chunks.value = []
  parentBlocks.value = []
  hasParentBlocks.value = false
  expandedParentIds.value = {}
  chunkPage.current = 1
  chunkPage.total = 0
  parentPage.current = 1
  parentPage.total = 0
  chunkViewMode.value = 'parent'
  chunkTableMode.value = 'table'
  clearChunkOverrides()
  chunksVisible.value = true
  const parentTotal = await loadParentBlocks(1)
  if (parentTotal > 0) {
    hasParentBlocks.value = true
    chunkViewMode.value = 'parent'
  } else {
    hasParentBlocks.value = false
    chunkViewMode.value = 'flat'
    await loadChunks(1)
  }
}

/** 术语类型编码 → 中文（表格、新增 toast、编辑 toast 共用这一处，避免三份拷贝迟早对不上） */
function termTypeLabel(type) {
  return type === 'part' ? '部位' : '症状'
}

// —— 术语白名单 ——
const terms = ref([])
const termLoading = ref(false)
const termQuery = reactive({ keyword: '', enabled: '', source: '' })
const termPage = reactive({ current: 1, size: 10, total: 0 })
/** 「待确认」条数：模型抽取且未生效。**与筛选无关**——它答的是"这一库里积压了多少待确认"，
 *  所以固定按最严口径另查一次，而不是用当前列表的 total（那样切个筛选数字就变了，会骗人） */
const termPendingCount = ref(0)
const termBatchEnabling = ref(false)

async function loadTerms() {
  termLoading.value = true
  try {
    const data = await pageKbTerms({
      page: termPage.current,
      size: termPage.size,
      keyword: termQuery.keyword || undefined,
      enabled: termQuery.enabled === '' ? undefined : termQuery.enabled,
      source: termQuery.source || undefined
    })
    terms.value = data.records || []
    termPage.total = data.total || 0
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    termLoading.value = false
  }
  // 待确认计数与列表同源但不同口径：固定 source=llm_extract + enabled=false 查一次 total。
  // size=1 就够——只要 total，但取不到时（接口失败）不要把它显示成 0，那会让人以为没有待确认
  try {
    const pending = await pageKbTerms({
      page: 1, size: 1, source: 'llm_extract', enabled: false
    })
    termPendingCount.value = pending.total || 0
  } catch {
    // 计数失败不影响列表本身：按钮靠 termPendingCount 为 0 禁用，此刻它保持上一次的值，
    // 比"静默变成 0 然后允许点空列表"要好
  }
}

function searchTerms() {
  termPage.current = 1
  loadTerms()
}

function onTermSize(size) {
  applySizeChange(termPage, size, loadTerms)
}

async function onToggleTerm(row) {
  try {
    const updated = await toggleKbTerm(row.id)
    row.enabled = updated.enabled
    ElMessage.success(updated.enabled ? `已启用「${row.term}」` : `已停用「${row.term}」`)
    // 停用一条 llm_extract 的词会让它立刻变成「待确认」（口径 source=llm_extract && enabled=0），
    // 重拉列表顺带重算待确认计数——否则徽标与「全部启用」按钮停在翻转前的状态
    await loadTerms()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onDeleteTerm(row) {
  try {
    // 三件事缺一不可：说清"不再是入口判定的词"、说清"旧记录不受影响"、给出恢复路径。
    // 不能写成"永久删除"——它是逻辑删除，同词新增就能复活（见数据库设计.md §0.1）
    await ElMessageBox.confirm(
      `确认删除术语「${row.term}」？历史记录不受影响，后续可重新添加。`,
      '删除术语',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  try {
    await deleteKbTerm(row.id)
    // 删掉的是本页最后一条且不在第 1 页 → 先回退一页，否则会停在一页空白上
    if (terms.value.length === 1 && termPage.current > 1) {
      termPage.current -= 1
    }
    await loadTerms()
    ElMessage.success(`已删除「${row.term}」`)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

/**
 * 「全部启用」：先把待确认的 id 清单拿全（可能不止一页），再一次性提交。
 *
 * <p>**为什么先取 id 再发请求**：接口收 id 清单而不是"全部"——一个不可撤销的大动作不该有
 * 无参数的形态，清单同时也让 confirm 里能写出准确的条数（工单验收第 10 条）。
 *
 * <p>成功后**清空筛选并回第 1 页**：刚启用的词不在当前筛选条件下的概率很高
 * （比如正按"未生效"筛），留着筛选会让管理员看不到任何变化、以为点了没生效。
 */
async function onBatchEnable() {
  const ids = []
  for (let page = 1; ; page++) {
    const data = await pageKbTerms({
      page, size: 100, source: 'llm_extract', enabled: false
    })
    ids.push(...(data.records || []).map((t) => t.id))
    if (ids.length >= (data.total || 0) || !(data.records || []).length) break
  }
  if (!ids.length) {
    ElMessage.warning('没有待确认的术语')
    await loadTerms()
    return
  }
  try {
    // 说清条数与后果：启用不是破坏性操作，但候选池大时会显著改变患者端行为
    await ElMessageBox.confirm(
      `确认启用全部 ${ids.length} 条待确认术语？启用后立即生效。`,
      '全部启用',
      { confirmButtonText: '全部启用', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  termBatchEnabling.value = true
  try {
    const count = await batchEnableKbTerms(ids)
    // 清筛选 + 回第 1 页：否则刚启用的词可能落在筛选外，看不到变化
    Object.assign(termQuery, { keyword: '', enabled: '', source: '' })
    termPage.current = 1
    await loadTerms()
    ElMessage.success(`已启用 ${count} 条术语`)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    termBatchEnabling.value = false
  }
}

// —— 切分三档参数（KB 组里除审核开关外的那三项）——
// 与术语审核开关同一个 GET /kb/params 端点，这里只取切分那三项——
// 端点就绪前页面只渲染审核开关，那条"没有端点可改"的注释已作废。
const splitOpen = ref(false)
const splitParams = ref([])
const splitLoading = ref(false)
const splitSaving = ref(false)
const splitSummary = computed(() =>
  splitParams.value.length
    ? splitParams.value.map((p) => `${p.label} ${p.value}`).join(' · ')
    : '控制新入库文档的切片长度'
)

const SPLIT_KEYS = ['chunk.target.length', 'chunk.max.length', 'chunk.model.min.length', 'kb.parent.max_length']

async function loadSplitParams() {
  if (!splitOpen.value) return
  splitLoading.value = true
  try {
    const params = await getKbParams()
    // 按下标排序而不是 params 里的顺序：后端列表顺序变了不该让三档在页面上换位
    splitParams.value = SPLIT_KEYS.map((k) => params.find((p) => p.key === k)).filter(Boolean)
  } catch (e) {
    splitParams.value = []
    ElMessage.error(errText(e))
  } finally {
    splitLoading.value = false
  }
}

async function saveSplitParams() {
  if (!splitParams.value.length) return
  splitSaving.value = true
  try {
    await saveKbParams(splitParams.value.map((p) => ({ key: p.key, value: String(p.value) })))
    ElMessage.success('切分参数已保存')
    await loadSplitParams()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    splitSaving.value = false
  }
}

// 展开时才拉：默认收起，不为一个折叠面板在进页面时多发一次请求
watch(splitOpen, () => loadSplitParams())

// —— 知识库开关（共用同一份参数读取与乐观切换逻辑）——
const termRule = ref(null)
const termRuleLoading = ref(false)
const termRuleSaving = ref(false)

const termExtractRule = ref(null)
const termExtractLoading = ref(false)
const termExtractSaving = ref(false)

const parentRule = ref(null)
const parentRuleLoading = ref(false)
const parentRuleSaving = ref(false)

function syncKbFlags(params) {
  termRule.value = params.find((p) => p.key === 'term.manual.review') || null
  termExtractRule.value = params.find((p) => p.key === 'term.extract.enabled') || null
  parentRule.value = params.find((p) => p.key === 'kb.parent.enabled') || null
}

async function loadKbToggle(loadingRefs) {
  const refs = Array.isArray(loadingRefs) ? loadingRefs : [loadingRefs]
  refs.forEach((r) => { r.value = true })
  try {
    syncKbFlags(await getKbParams())
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    refs.forEach((r) => { r.value = false })
  }
}

async function saveKbToggle(targetRef, savingRef, enabled, { onMsg, offMsg }) {
  if (!targetRef.value) return
  const prev = targetRef.value.value
  const key = targetRef.value.key
  targetRef.value.value = enabled ? 'true' : 'false'
  savingRef.value = true
  try {
    await saveKbParams([{ key, value: String(targetRef.value.value) }])
    ElMessage.success(enabled ? onMsg : offMsg)
    syncKbFlags(await getKbParams())
  } catch (e) {
    targetRef.value.value = prev
    ElMessage.error(errText(e))
  } finally {
    savingRef.value = false
  }
}

function loadTermRule() {
  return loadKbToggle(termRuleLoading)
}

function loadDocFlags() {
  return loadKbToggle([termExtractLoading, parentRuleLoading])
}

function toggleTermRule(enabled) {
  return saveKbToggle(termRule, termRuleSaving, enabled, {
    onMsg: '已开启人工确认',
    offMsg: '已切换自动生效'
  })
}

function toggleTermExtract(enabled) {
  return saveKbToggle(termExtractRule, termExtractSaving, enabled, {
    onMsg: '已开启入库术语提取',
    offMsg: '已关闭入库术语提取（加快入库）'
  })
}

function toggleParentRule(enabled) {
  return saveKbToggle(parentRule, parentRuleSaving, enabled, {
    onMsg: '已开启父子块切分',
    offMsg: '已关闭父子块切分（仅生成平铺切片）'
  })
}

function filterPendingTerms() {
  Object.assign(termQuery, { keyword: '', source: 'llm_extract', enabled: false })
  termPage.current = 1
  loadTerms()
}

const termEditVisible = ref(false)
const termSaving = ref(false)
/** 新增与编辑共用：带 id 即编辑（预填当前行），不带即新增 */
const termForm = reactive({ id: '', term: '', type: 'symptom' })

/** 新增：空表单。类型默认「症状」——真实主诉里补得最多的是口语症状词 */
function openTermCreate() {
  Object.assign(termForm, { id: '', term: '', type: 'symptom' })
  termEditVisible.value = true
}

/** 编辑：预填当前行的词面与类型（启停不在这个表单里） */
function openTermEdit(row) {
  Object.assign(termForm, { id: row.id, term: row.term, type: row.type })
  termEditVisible.value = true
}

async function submitTerm() {
  termSaving.value = true
  try {
    if (termForm.id) {
      const updated = await updateKbTerm(termForm.id, { term: termForm.term, type: termForm.type })
      termEditVisible.value = false
      // 编辑是就地修正：**不动筛选、不回第 1 页**——管理员看着的那一行还在原处
      await loadTerms()
      ElMessage.success(`已保存「${updated.term}」`)
    } else {
      const created = await createKbTerm({ term: termForm.term, type: termForm.type })
      termEditVisible.value = false
      // 清空筛选并回到第 1 页：否则新词可能落在筛选条件外，管理员看不到自己刚加的东西、以为没成功
      Object.assign(termQuery, { keyword: '', enabled: '', source: '' })
      termPage.current = 1
      await loadTerms()
      ElMessage.success(`已新增「${created.term}」`)
    }
  } catch (e) {
    // 校验/判重的规则在 kb：直接用后端文案，前端不另拼一套判断
    ElMessage.error(errText(e))
  } finally {
    termSaving.value = false
  }
}

function resolveDeptId(raw) {
  if (!raw) return ''
  const hit = depts.value.find((d) => String(d.id) === String(raw))
  return hit ? hit.id : String(raw)
}

watch(
  () => [route.query.tab, route.query.deptId],
  ([targetTab, targetDeptId]) => {
    if (targetDeptId) {
      docQuery.deptId = resolveDeptId(targetDeptId)
      docPage.current = 1
    }
    if (targetTab && VALID_TABS.has(String(targetTab))) {
      switchTab(String(targetTab))
    }
    if ((!targetTab || String(targetTab) === 'doc') && targetDeptId) {
      loadDocs()
    }
  }
)

onMounted(async () => {
  await loadDepts()
  if (route.query.deptId) {
    docQuery.deptId = resolveDeptId(route.query.deptId)
  }
  await loadDocs()
  const initialTab = route.query.tab ? String(route.query.tab) : ''
  if (VALID_TABS.has(initialTab) && initialTab !== 'doc') {
    switchTab(initialTab)
  } else {
    loadDocFlags()
  }
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.kb-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}
/* 切分参数展开表单容器 */
.kb-split-body {
  padding: 14px 16px 6px;
  margin-bottom: 12px;
  background: var(--bg);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
}
/* 「待确认 N · 全部启用」：横条跟着工具栏同一套间距，按钮贴右端 */
.kb-pending {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  padding: 9px 14px;
  background: var(--wash);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
}
.kb-pending .a-panel__hint b {
  color: var(--warn);
}
.kb-pending__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
  flex-shrink: 0;
}
.kb-fail {
  color: var(--err);
}
/* 选中文件画进拖拽框：长文件名省略号截断（全名 title），✕ 移除重选 */
/* EP 的 .el-upload 是 inline-flex 收缩布局、无宽度约束——不钉死它，拖拽框和提示
   会按内容撑到比弹窗还宽（真踩过：长文件名把卡片顶出边框、大小被挤出屏幕） */
.a-upload { display: block; width: 100%; }
.a-upload :deep(.el-upload) {
  display: block;
  width: 100%;
}
.a-upload :deep(.el-upload-dragger) {
  box-sizing: border-box;
  width: 100%;
  padding: 28px 16px;
}
.a-upload__file {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding: 0 12px;
}
.a-upload__file-icon { flex: none; color: var(--el-color-primary); }
.a-upload__file-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  color: var(--el-text-color-primary);
}
.a-upload__file-size { flex: none; font-size: 11px; color: var(--el-text-color-secondary); }
.a-upload__file-remove {
  flex: none;
  cursor: pointer;
  color: var(--el-text-color-secondary);
}
.a-upload__file-remove:hover { color: var(--el-color-danger); }
.a-upload__swap { font-size: 11px; color: var(--el-text-color-secondary); margin-top: 8px; }
/* 切片卡片：**沿用原有样式**（2026-10-01 曾擅自改成"大纲+左竖条"被否——
   用户只要换块内的文字展示，不是换整套布局）。以下只保留块内新增的两处：类型 tag 与块号 */
.kb-chunks {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.kb-chunk {
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 12px;
  background: var(--card);
}
.kb-chunk__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}
.kb-drawer-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  min-width: 0;
  padding-right: 8px;
}
.kb-drawer-hd__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.kb-chunk__mode {
  display: inline-flex;
  align-items: center;
  padding: 2px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--wash);
  flex-shrink: 0;
}
.kb-chunk__mode--item {
  margin-left: auto;
}
.kb-chunk__mode-btn {
  height: 24px;
  padding: 0 10px;
  border: none;
  border-radius: 4px;
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, color .18s ease;
}
.kb-chunk__mode-btn:hover {
  color: var(--ink);
}
.kb-chunk__mode-btn.is-on {
  background: var(--card);
  color: var(--accent);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, .06);
}
.kb-chunk__seq {
  font-size: 11px;
  color: var(--ink-2);
}
.kb-chunk__title {
  font-size: 13px;
  color: var(--ink);
  font-weight: 700;
}
.kb-chunk__no {
  font-size: 11px;
  color: var(--ink-2);
}
.kb-parent__foot {
  margin-top: 8px;
  display: flex;
  align-items: center;
}
.kb-parent__toggle {
  padding: 0;
  border: none;
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--accent);
  cursor: pointer;
}
.kb-parent__toggle:hover {
  text-decoration: underline;
}
.kb-parent__children {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.kb-chunk--child {
  background: var(--bg);
}
</style>
