package com.guide.kb.split;

import com.guide.common.model.LayoutBlock;
import com.guide.kb.dto.ChunkInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 切分三层的行为约束。用桩替换模型切——切分策略本身不该把模型调用焊死在里面。
 */
class DocSplitterTest {

    private static final SplitParams PARAMS = new SplitParams(100, 200, 300);

    private final StubModelSplitter modelSplitter = new StubModelSplitter();
    private final DocSplitter splitter = new DocSplitter(modelSplitter);

    @Test
    @DisplayName("结构切：标题自己成一片（chunk_type=title），正文归到最近的标题下")
    void structureSplitByHeadings() {
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("心血管内科分诊知识", null),
                LayoutBlock.text("劳力性胸闷多见于冠心病。", null),
                LayoutBlock.title("呼吸内科", null),
                LayoutBlock.text("咳嗽伴发热建议首诊呼吸内科。", null)
        ), PARAMS, "知识库文档");

        assertThat(chunks).hasSize(4);
        // 标题片：标题即正文；正文片：带着标题但正文里不重复它
        assertThat(chunks).extracting(ChunkInput::type).containsExactly(
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TEXT,
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TEXT);
        assertThat(chunks.get(0).title()).isEqualTo("心血管内科分诊知识");
        assertThat(chunks.get(0).content()).isEqualTo("心血管内科分诊知识");
        assertThat(chunks.get(1).title()).isEqualTo("心血管内科分诊知识");
        assertThat(chunks.get(1).content()).isEqualTo("劳力性胸闷多见于冠心病。");
        assertThat(chunks.get(2).type()).isEqualTo(LayoutBlock.BlockType.TITLE);
        assertThat(chunks.get(2).content()).isEqualTo("呼吸内科");
        assertThat(chunks.get(3).title()).isEqualTo("呼吸内科");
    }

    @Test
    @DisplayName("标题片与正文片成对出现：每个标题恰好一条标题片，不重复不遗漏")
    void everyHeadingBecomesExactlyOneTitleChunk() {
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("4.2 深层编号", null),
                // 连续标题：中间没有正文
                LayoutBlock.title("4.2.1 三级", null),
                LayoutBlock.text("形如 4.2.1 的三级标题。", null)
        ), PARAMS, "文档");

        assertThat(chunks).extracting(ChunkInput::type).containsExactly(
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TEXT);
        assertThat(chunks).extracting(ChunkInput::content).containsExactly(
                "4.2 深层编号", "4.2.1 三级", "形如 4.2.1 的三级标题。");
    }

    @Test
    @DisplayName("表格块整块入 chunk，不参与正文切分，title 取最近标题")
    void tableBecomesOwnChunk() {
        String markdown = "| 症状 | 首诊科室 |\n| --- | --- |\n| 劳力性胸闷 | 心血管内科 |";
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("鉴别表", null),
                LayoutBlock.text("下表用于快速对照。", null),
                LayoutBlock.table(markdown, null)
        ), PARAMS, "知识库文档");

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(2).content()).isEqualTo(markdown);
        assertThat(chunks.get(2).title()).isEqualTo("鉴别表");
        assertThat(chunks.get(2).type()).isEqualTo(LayoutBlock.BlockType.TABLE);
    }

    @Test
    @DisplayName("递归切：超长正文按分隔符切开，每块不超上限，正文拼回与原文一致")
    void recursiveSplitKeepsEveryChar() {
        String text = ("一".repeat(90) + "。").repeat(5);
        // 有标题 → 不触发模型切，这一条只考递归切
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("标题", null),
                LayoutBlock.text(text, null)), PARAMS, "文档");

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(200));
        // 标题片(=标题)之外，正文片拼回来必须与原文一字不差
        assertThat(String.join("", bodyContents(chunks))).isEqualTo(text);
        assertThat(modelSplitter.calls).isZero();
    }

    @Test
    @DisplayName("递归切：整段没有分隔符时按上限硬切，不丢字")
    void recursiveSplitHardCutsWhenNoSeparator() {
        String text = "啊".repeat(500);
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("标题", null),
                LayoutBlock.text(text, null)), PARAMS, "文档");

        assertThat(chunks).hasSize(4); // 1 条标题片 + 3 条正文片
        assertThat(String.join("", bodyContents(chunks))).isEqualTo(text);
    }

    /** 正文片（排除标题片）的 content，用于"拼回原文"这类校验 */
    private List<String> bodyContents(List<ChunkInput> chunks) {
        return chunks.stream()
                .filter(c -> c.type() != LayoutBlock.BlockType.TITLE)
                .map(ChunkInput::content)
                .toList();
    }

    @Test
    @DisplayName("模型切只在「无标题且够长」时出场，只给边界")
    void modelSplitOnlyForLongUntitledText() {
        String text = "一".repeat(320);
        modelSplitter.result = List.of("一".repeat(160), "一".repeat(160));

        List<ChunkInput> chunks = splitter.split(List.of(LayoutBlock.text(text, null)), PARAMS, "文档");

        assertThat(modelSplitter.calls).isEqualTo(1);
        assertThat(chunks).hasSize(2);
        // 模型不给 title —— title 回落文档标题，不是模型编的
        assertThat(chunks).allSatisfy(c -> assertThat(c.title()).isEqualTo("文档"));
    }

    @Test
    @DisplayName("有标题的长文本不走模型切：结构切已经给了边界")
    void titledTextNeverCallsModel() {
        String text = "一".repeat(320);
        splitter.split(List.of(
                LayoutBlock.title("标题", null),
                LayoutBlock.text(text, null)
        ), PARAMS, "文档");

        assertThat(modelSplitter.calls).isZero();
    }

    @Test
    @DisplayName("产出校验：模型切结果拼不回原文 → 抛（不能编一份看起来合理的切分）")
    void modelSplitValidationRejectsLostText() {
        modelSplitter.result = List.of("一".repeat(160), "二".repeat(160));

        assertThatThrownBy(() -> splitter.split(
                List.of(LayoutBlock.text("一".repeat(320), null)), PARAMS, "文档"))
                .isInstanceOf(SplitValidationException.class)
                .hasMessageContaining("与原文不一致");
    }

    @Test
    @DisplayName("产出校验：全角空格与不换行空格不算丢字（中文报刊的段首缩进会被模型丢掉）")
    void modelSplitValidationIgnoresUnicodeWhitespace() {
        // 1170→1164 那次真机的成因：原文含 U+3000，Java 的 \s 不认它，模型输出又是没有缩进的
        String text = "一".repeat(90) + "　" + "一".repeat(68) + " " + "二".repeat(160);
        // 模型按语义切两段，缩进与不换行空格都没保留——这不是改字
        modelSplitter.result = List.of("一".repeat(158), "二".repeat(160));

        List<ChunkInput> chunks = splitter.split(List.of(LayoutBlock.text(text, null)), PARAMS, "文档");

        assertThat(chunks).hasSize(2);
    }

    @Test
    @DisplayName("产出校验：只返回一块 = 它没有切")
    void modelSplitValidationRejectsSingleChunk() {
        modelSplitter.result = List.of("一".repeat(320));

        assertThatThrownBy(() -> splitter.split(
                List.of(LayoutBlock.text("一".repeat(320), null)), PARAMS, "文档"))
                .isInstanceOf(SplitValidationException.class)
                .hasMessageContaining("未给出切分");
    }

    @Test
    @DisplayName("产出校验：过碎切片 → 抛（语义已被切断）")
    void modelSplitValidationRejectsTinyChunks() {
        modelSplitter.result = List.of("一".repeat(10), "一".repeat(310));

        assertThatThrownBy(() -> splitter.split(
                List.of(LayoutBlock.text("一".repeat(320), null)), PARAMS, "文档"))
                .isInstanceOf(SplitValidationException.class)
                .hasMessageContaining("过碎");
    }

    @Test
    @DisplayName("模型切产出超长块时，递归切仍兜底（无条件）")
    void recursiveStillAppliesToModelChunks() {
        modelSplitter.result = List.of("一".repeat(60), "二".repeat(260));

        List<ChunkInput> chunks = splitter.split(
                List.of(LayoutBlock.text("一".repeat(60) + "二".repeat(260), null)), PARAMS, "文档");

        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(200));
        assertThat(String.join("", chunks.stream().map(ChunkInput::content).toList()))
                .isEqualTo("一".repeat(60) + "二".repeat(260));
    }

    @Test
    @DisplayName("seq 从 1 连续编号；title 超长截到 255")
    void seqAndTitleTruncation() {
        String longTitle = "标".repeat(300);
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title(longTitle, null),
                LayoutBlock.text("正文一。", null),
                LayoutBlock.title("第二节", null),
                LayoutBlock.text("正文二。", null)
        ), PARAMS, "文档");

        assertThat(chunks).extracting(ChunkInput::seq).containsExactly(1, 2, 3, 4);
        // 标题超长截到 255（标题片与紧随的正文片都按同一口径截）
        assertThat(chunks.get(0).title()).hasSize(255);
        assertThat(chunks.get(1).title()).hasSize(255);
    }

    @Test
    @DisplayName("标题片与正文片交替：连续标题各自成片，浅层标题的文字不会凭空消失")
    void consecutiveHeadingsEachBecomeChunks() {
        // 实测形态（多级标题测试文档）：4.2 直接跟 4.2.1，中间没有正文
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("4.2 深层编号", null),
                LayoutBlock.title("4.2.1 三级", null),
                LayoutBlock.text("形如 4.2.1 的三级标题。", null)
        ), PARAMS, "文档");

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).title()).isEqualTo("4.2 深层编号");
        assertThat(chunks.get(0).content()).isEqualTo("4.2 深层编号");
        assertThat(chunks.get(1).content()).isEqualTo("4.2.1 三级");
        // 正文片带最近标题（归属靠 title 列），正文里不重复标题文字
        assertThat(chunks.get(2).title()).isEqualTo("4.2.1 三级");
        assertThat(chunks.get(2).content()).isEqualTo("形如 4.2.1 的三级标题。");
    }

    @Test
    @DisplayName("表格片也带最近标题，且标题只出一条标题片（不重复、不遗漏）")
    void titleChunkAndTableChunkCoexist() {
        String markdown = "| 症状 | 首诊科室 |\n| --- | --- |\n| 劳力性胸闷 | 心血管内科 |";
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("鉴别表", null),
                LayoutBlock.table(markdown, null),
                LayoutBlock.title("下一节", null),
                LayoutBlock.text("正文。", null)
        ), PARAMS, "文档");

        assertThat(chunks).hasSize(4);
        assertThat(chunks).extracting(ChunkInput::type).containsExactly(
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TABLE,
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TEXT);
        assertThat(chunks).extracting(ChunkInput::title)
                .containsExactly("鉴别表", "鉴别表", "下一节", "下一节");
    }

    @Test
    @DisplayName("空块与空白块被跳过；一个都没切出来时返回空列表")
    void skipsBlankBlocks() {
        assertThat(splitter.split(List.of(
                LayoutBlock.text("   ", null),
                LayoutBlock.title("", null)
        ), PARAMS, "文档")).isEmpty();
    }

    @Test
    @DisplayName("参数归一：上限不得小于目标，模型门槛不得低于上限")
    void paramsNormalised() {
        SplitParams params = new SplitParams(500, 100, 10);
        assertThat(params.maxLength()).isEqualTo(500);
        assertThat(params.modelMinLength()).isEqualTo(500);
        assertThat(SplitParams.defaults().minChunkLength()).isEqualTo(100);
    }

    @Test
    @DisplayName("枚举里每一种块类型都被切分收下（新增类型而 switch 没跟上会静默丢内容）")
    void everyBlockTypeIsHandled() {
        for (LayoutBlock.BlockType type : LayoutBlock.BlockType.values()) {
            String marker = "内容-" + type.name();
            LayoutBlock block = type == LayoutBlock.BlockType.TABLE
                    ? LayoutBlock.table("| " + marker + " |", null)
                    : LayoutBlock.of(type, marker, null);

            List<ChunkInput> chunks = splitter.split(List.of(block), PARAMS, "文档");

            assertThat(chunks).as("块类型 %s 应产出切片", type).isNotEmpty();
            assertThat(chunks).as("块类型 %s 的内容应被保留", type)
                    .anySatisfy(chunk -> assertThat(chunk.title() + "|" + chunk.content()).contains(marker));
        }
    }

    @Test
    @DisplayName("图表、图片、代码、公式各自独立成片；页眉页脚按正文处理")
    void nonBoundaryTypesAndStandaloneMedia() {
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("产品简介", null),
                LayoutBlock.of(LayoutBlock.BlockType.FIGURE, "图 1 发布流程示意", null),
                LayoutBlock.of(LayoutBlock.BlockType.CODE, "print(1)", null),
                LayoutBlock.of(LayoutBlock.BlockType.FOOTER, "第 1 页", null)
        ), PARAMS, "文档");

        assertThat(chunks).hasSize(4);
        assertThat(chunks).extracting(ChunkInput::type).containsExactly(
                LayoutBlock.BlockType.TITLE,
                LayoutBlock.BlockType.FIGURE,
                LayoutBlock.BlockType.CODE,
                LayoutBlock.BlockType.FOOTER);
        assertThat(chunks.get(1).content()).isEqualTo("图 1 发布流程示意");
        assertThat(chunks.get(2).content()).isEqualTo("print(1)");
        assertThat(chunks.get(3).content()).isEqualTo("第 1 页");
    }

    @Test
    @DisplayName("递归切分支持参考项目风格的尾部重叠（overlapLength > 0），且总长度不超 maxLength")
    void recursiveSplitAppliesTailOverlapWithinBudget() {
        SplitParams withOverlap = new SplitParams(60, 120, 300, true, 500, 20);
        String text = ("第一句症状描述包含发热咳嗽。" + "第二句补充持续时间三天。").repeat(6);
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("症状", null),
                LayoutBlock.text(text, null)
        ), withOverlap, "手册");

        List<ChunkInput> body = chunks.stream().filter(c -> c.type() == LayoutBlock.BlockType.TEXT).toList();
        assertThat(body).hasSizeGreaterThan(1);
        assertThat(body).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(120));
        // 相邻正文切片出现尾部重叠内容（后一片开头来自前一片末尾）
        String prev = body.get(0).content();
        String curr = body.get(1).content();
        int sepIdx = curr.indexOf('\n');
        assertThat(sepIdx).isGreaterThan(0);
        String overlapPrefix = curr.substring(0, sepIdx);
        assertThat(overlapPrefix.length()).isLessThanOrEqualTo(20);
        assertThat(prev).endsWith(overlapPrefix);
    }

    @Test
    @DisplayName("图片块夹在两段正文中间时独立成片，保留 IMAGE 类型及 markdown 图片链接")
    void imageBlockBetweenTextChunksStaysStandalone() {
        String imgMd = "![季节性流感分层示意图](/api/admin/kb/docs/d1/images/1.png)";
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("五、科学治疗", null),
                LayoutBlock.text("感染流感后，轻症以对症支持为主。", null),
                new LayoutBlock(LayoutBlock.BlockType.IMAGE, "季节性流感分层示意图", imgMd, null),
                LayoutBlock.text("高危人群应及时就医。", null)
        ), PARAMS, "文档");

        assertThat(chunks).extracting(ChunkInput::type).containsExactly(
                LayoutBlock.BlockType.TITLE,
                LayoutBlock.BlockType.TEXT,
                LayoutBlock.BlockType.IMAGE,
                LayoutBlock.BlockType.TEXT);
        assertThat(chunks.get(2).title()).isEqualTo("五、科学治疗");
        assertThat(chunks.get(2).content()).isEqualTo(imgMd);
    }

    @Test
    @DisplayName("父子块关闭时仅产平铺切片：parents 为空，全部 chunkParentSeqs 为 null，子块序列与 split 一致")
    void splitWithParentsDisabledProducesNoParents() {
        SplitParams disabled = new SplitParams(100, 200, 300, false, 1400);
        List<LayoutBlock> blocks = List.of(
                LayoutBlock.title("三、胸痛跨科室鉴别决策表", null),
                LayoutBlock.table("| 胸痛特征 | 科室 |\n| --- | --- |\n| 压榨感 | 心血管内科 |", null),
                LayoutBlock.table("| 胸痛特征 | 科室 |\n| --- | --- |\n| 呼吸加重 | 呼吸内科 |", null)
        );

        DocSplitter.SplitOutput out = splitter.splitWithParents(blocks, disabled, "鉴别手册");

        assertThat(out.parents()).isEmpty();
        assertThat(out.chunks()).isEqualTo(splitter.split(blocks, disabled, "鉴别手册"));
        assertThat(out.chunkParentSeqs()).containsExactly(null, null, null);
    }

    @Test
    @DisplayName("父子块开启：同小节内跨页双表格块聚合到同一父块，TITLE 片独立且不计入 childCount")
    void splitWithParentsAggregatesCrossPageTablesInSameSection() {
        SplitParams enabled = new SplitParams(100, 200, 300, true, 1400);
        String tablePage0 = "| 胸痛特征 | 推荐科室 |\n| --- | --- |\n| 劳力性压榨痛 | 心血管内科 |";
        String tablePage1 = "| 胸痛特征 | 推荐科室 |\n| --- | --- |\n| 吸气刺痛 | 呼吸内科 |";
        List<LayoutBlock> blocks = List.of(
                LayoutBlock.title("三、胸痛跨科室鉴别决策表", null),
                LayoutBlock.table(tablePage0, null),
                LayoutBlock.table(tablePage1, null),
                LayoutBlock.title("四、急诊分流", null),
                LayoutBlock.text("伴有冷汗血压下降者立即急诊。", null)
        );

        DocSplitter.SplitOutput out = splitter.splitWithParents(blocks, enabled, "鉴别手册");

        assertThat(out.chunks()).isEqualTo(splitter.split(blocks, enabled, "鉴别手册"));
        assertThat(out.parents()).hasSize(2);

        DocSplitter.ParentDraft first = out.parents().get(0);
        assertThat(first.seq()).isEqualTo(1);
        assertThat(first.title()).isEqualTo("三、胸痛跨科室鉴别决策表");
        assertThat(first.childCount()).isEqualTo(2);
        assertThat(first.content()).isEqualTo(tablePage0 + "\n\n" + tablePage1);

        DocSplitter.ParentDraft second = out.parents().get(1);
        assertThat(second.seq()).isEqualTo(2);
        assertThat(second.title()).isEqualTo("四、急诊分流");
        assertThat(second.childCount()).isEqualTo(1);

        // chunkParentSeqs：TITLE 为 null，非 TITLE 按顺序对应父块序号
        assertThat(out.chunkParentSeqs()).containsExactly(null, 1, 1, null, 2);
    }

    @Test
    @DisplayName("父子块按 parentMaxLength 窗口拆分：同小节超限拆成多个父块，单子块超限独立成 1-child 父块")
    void splitWithParentsRespectsParentMaxLengthWindow() {
        // 每块子块 120 字，parentMaxLength = 250：前两块 120+2+120=242 <= 250 合并，第三块溢出另起父块
        SplitParams enabled = new SplitParams(100, 200, 300, true, 250);
        String longBody = ("甲".repeat(119) + "。").repeat(3); // 3 块，每块 120 字
        String singleOversizedTable = "|" + "超".repeat(298) + "|"; // 300 字，单独超 250 上限
        List<LayoutBlock> blocks = List.of(
                LayoutBlock.title("长小节", null),
                LayoutBlock.text(longBody, null),
                LayoutBlock.table(singleOversizedTable, null)
        );

        DocSplitter.SplitOutput out = splitter.splitWithParents(blocks, enabled, "文档");

        assertThat(out.parents()).hasSize(3);
        assertThat(out.parents().get(0).childCount()).isEqualTo(2);
        assertThat(out.parents().get(1).childCount()).isEqualTo(1);
        assertThat(out.parents().get(2).childCount()).isEqualTo(1);
        assertThat(out.parents().get(2).content()).isEqualTo(singleOversizedTable);
        assertThat(out.chunkParentSeqs()).containsExactly(null, 1, 1, 2, 3);
    }

    @Test
    @DisplayName("超长表格按完整数据行拆分，每片自动重复首表表头与分隔行，不腰斩单行")
    void oversizedTableSplitsByRowWithRepeatedHeader() {
        String header = "| 症状 | 推荐科室 | 说明 |";
        String sep = "| --- | --- | --- |";
        StringBuilder md = new StringBuilder(header).append('\n').append(sep);
        for (int i = 1; i <= 12; i++) {
            md.append("\n| 症状编号").append(i).append(" | 科室").append(i).append(" | ").append("详".repeat(20)).append(" |");
        }
        SplitParams params = new SplitParams(100, 180, 300);

        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("跨页大表", null),
                LayoutBlock.table(md.toString(), 0)
        ), params, "手册");

        List<ChunkInput> tableChunks = chunks.stream()
                .filter(c -> c.type() == LayoutBlock.BlockType.TABLE)
                .toList();
        assertThat(tableChunks).hasSizeGreaterThan(1);
        assertThat(tableChunks).allSatisfy(c -> {
            assertThat(c.content()).startsWith(header + "\n" + sep + "\n");
            assertThat(c.content().length()).isLessThanOrEqualTo(params.maxLength());
        });
        String joined = tableChunks.stream().map(ChunkInput::content).reduce("", (a, b) -> a + "\n" + b);
        for (int i = 1; i <= 12; i++) {
            assertThat(joined).contains("症状编号" + i);
        }
    }

    @Test
    @DisplayName("语义切分：按句间 Jaccard 重合度在主题切换处断开，且切完不补重叠")
    void semanticSplitBreaksOnTopicShiftWithoutOverlap() {
        SplitParams semanticParams = new SplitParams(
                100, 300, 500, true, 1400, 30,
                true, true, 30, 260, 0.25,
                200, 1000, 40, true, 3500);
        String topicA = "患者出现反复胸闷气短心悸症状。胸闷多在剧烈运动爬楼后明显加重。";
        String topicB = "皮肤科湿疹皮炎表现为红斑丘疹瘙痒脱屑。外用炉甘石洗剂可缓解局部刺激。";
        List<ChunkInput> chunks = splitter.split(List.of(
                LayoutBlock.title("跨主题正文", null),
                LayoutBlock.text(topicA + topicB, null)
        ), semanticParams, "手册");

        List<ChunkInput> body = chunks.stream().filter(c -> c.type() == LayoutBlock.BlockType.TEXT).toList();
        assertThat(body).hasSizeGreaterThanOrEqualTo(2);
        assertThat(body.get(0).content()).contains("胸闷");
        assertThat(body.get(1).content()).contains("湿疹");
        // 语义切完不补重叠：第二块不带第一块尾部拼接的换行前缀
        assertThat(body.get(1).content()).doesNotContain("\n");
    }

    @Test
    @DisplayName("关闭结构切块时：标题不作为小节边界，父块按窗口连续打包且标题片仍保持独立")
    void disablingStructureSplitPacksParentsAcrossTitles() {
        SplitParams noStructure = new SplitParams(
                100, 200, 500, true, 1400, 0,
                false, false, 240, 700, 0.18,
                480, 1600, 0, false, 3500);
        DocSplitter.SplitOutput out = splitter.splitWithParents(List.of(
                LayoutBlock.title("第一节", null),
                LayoutBlock.text("第一节正文内容。", null),
                LayoutBlock.title("第二节", null),
                LayoutBlock.text("第二节正文内容。", null)
        ), noStructure, "手册");

        assertThat(out.chunks()).extracting(ChunkInput::type).containsExactly(
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TEXT,
                LayoutBlock.BlockType.TITLE, LayoutBlock.BlockType.TEXT);
        // 标题片依然不进父块（parentSeq=null），正文跨标题连续聚合成同一个父块
        assertThat(out.chunkParentSeqs()).containsExactly(null, 1, null, 1);
        assertThat(out.parents()).hasSize(1);
        assertThat(out.parents().get(0).childCount()).isEqualTo(2);
        assertThat(out.parents().get(0).content()).isEqualTo("第一节正文内容。\n\n第二节正文内容。");
        assertThat(out.chunks().get(1).title()).isEqualTo("手册");
        assertThat(out.chunks().get(3).title()).isEqualTo("手册");
    }

    @Test
    @DisplayName("模型切开关关闭或超 llmMaxChars 预拆：关闭时不调模型，超长时按 llmMaxChars 分段调用")
    void llmSplitToggleAndMaxCharsPreSplit() {
        SplitParams llmOff = new SplitParams(
                100, 200, 300, true, 1400, 0,
                true, false, 240, 700, 0.18,
                480, 1600, 0, false, 3500);
        String text = "甲".repeat(320);
        splitter.split(List.of(LayoutBlock.text(text, null)), llmOff, "文档");
        assertThat(modelSplitter.calls).isZero();

        SplitParams llmPreSplit = new SplitParams(
                60, 120, 150, true, 1400, 0,
                true, false, 240, 700, 0.18,
                480, 1600, 0, true, 160);
        StubModelSplitter dynamic = new StubModelSplitter();
        dynamic.splitFn = s -> {
            int mid = s.length() / 2;
            return List.of(s.substring(0, mid), s.substring(mid));
        };
        DocSplitter preSplitter = new DocSplitter(dynamic);
        List<ChunkInput> chunks = preSplitter.split(
                List.of(LayoutBlock.text("乙".repeat(320), null)), llmPreSplit, "文档");
        assertThat(dynamic.calls).isEqualTo(2);
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(120));
    }

    @Test
    @DisplayName("父块重叠：同小节相邻正文父块保留尾部重叠前缀，且总长不超父块上限")
    void parentWindowAppliesOverlapWithinBudget() {
        SplitParams withParentOverlap = new SplitParams(
                60, 100, 300, true, 160, 0,
                true, false, 240, 700, 0.18,
                480, 1600, 20, false, 3500);
        String body = ("一".repeat(88) + "。").repeat(3);
        DocSplitter.SplitOutput out = splitter.splitWithParents(List.of(
                LayoutBlock.title("长节", null),
                LayoutBlock.text(body, null)
        ), withParentOverlap, "手册");

        assertThat(out.parents()).hasSizeGreaterThan(1);
        assertThat(out.parents()).allSatisfy(p -> assertThat(p.content().length()).isLessThanOrEqualTo(160));
        String prev = out.parents().get(0).content();
        String curr = out.parents().get(1).content();
        int nl = curr.indexOf('\n');
        assertThat(nl).isGreaterThan(0);
        assertThat(prev).endsWith(curr.substring(0, nl));
    }

    /** 模型切桩：只记录调用次数并回放预设结果 */
    private static final class StubModelSplitter implements ModelSplitter {

        private List<String> result = new ArrayList<>();
        private java.util.function.Function<String, List<String>> splitFn;
        private int calls;

        @Override
        public List<String> split(String text, SplitParams params) {
            calls++;
            return splitFn != null ? splitFn.apply(text) : result;
        }
    }
}
