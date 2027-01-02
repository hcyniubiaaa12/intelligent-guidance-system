package com.guide.llm.client;

import com.guide.common.model.LayoutBlock;
import com.guide.common.model.MarkdownTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 跨页表格合并器单测：覆盖页码连续、列数硬门槛、表头哈希、无表头坐标兜底、
 * 页眉页脚跳过、正文/标题阻断、3 页链式合并、#8 残段与 docx 同页码边界。
 */
class CrossPageTableMergerTest {

    private static final Map<Integer, Double> PAGE_HEIGHT = Map.of(0, 1000.0, 1, 1000.0, 2, 1000.0);

    @Test
    @DisplayName("表头哈希：全角/半角/空白/大小写归一化一致；单位差异与分隔符碰撞均不误匹配")
    void headerHashNormalizationAndCollisionSafety() {
        String h1 = MarkdownTable.computeHeaderHash(List.of(" 症状 ", "金额（元）", "Dept"));
        String h2 = MarkdownTable.computeHeaderHash(List.of("症状", "金额(元)", "dept"));
        String hUnit = MarkdownTable.computeHeaderHash(List.of("症状", "金额(万元)", "dept"));
        String c1 = MarkdownTable.computeHeaderHash(List.of("a|b", "c"));
        String c2 = MarkdownTable.computeHeaderHash(List.of("a", "b|c"));

        assertThat(h1).isEqualTo(h2);
        assertThat(h1).isNotEqualTo(hUnit);
        assertThat(c1).isNotEqualTo(c2);
    }

    @Test
    @DisplayName("轨 A（重复表头）：页码连续 + 列数相同 + 表头哈希相同 → 去重续表表头并合并数据行")
    void mergesRepeatedHeaderTableAcrossPages() {
        LayoutBlock t0 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 600, 520, 920), 2);
        LayoutBlock t1 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 咳嗽 | 呼吸内科 |",
                1, new LayoutBlock.BBox(80, 60, 520, 260), 2);

        List<LayoutBlock> merged = CrossPageTableMerger.merge(List.of(t0, t1), PAGE_HEIGHT);

        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).pageNum()).isZero();
        assertThat(merged.get(0).effectiveEndPage()).isEqualTo(1);
        assertThat(merged.get(0).markdown()).isEqualTo(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |\n| 咳嗽 | 呼吸内科 |");
    }

    @Test
    @DisplayName("轨 B（无重复表头）：列数相同 + 贴页底/页顶 + 水平对齐 → 保留续表首行作数据行")
    void mergesHeadlessContinuationUsingBBox() {
        LayoutBlock t0 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 620, 520, 940), 2);
        // DocumentMind 把第 2 页第一行数据误当成表头
        LayoutBlock t1 = LayoutBlock.table(
                "| 咳嗽 | 呼吸内科 |\n| --- | --- |\n| 腹痛 | 消化内科 |",
                1, new LayoutBlock.BBox(80, 80, 520, 280), 2);

        List<LayoutBlock> merged = CrossPageTableMerger.merge(List.of(t0, t1), PAGE_HEIGHT);

        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).markdown()).isEqualTo(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |\n| 咳嗽 | 呼吸内科 |\n| 腹痛 | 消化内科 |");
    }

    @Test
    @DisplayName("轨 B 兼容 #8 跨页残段：仅「孤行 + 尾分隔行」无后续行时仍能合并并丢弃尾分隔行")
    void mergesOrphanRowResidual() {
        LayoutBlock t0 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 650, 520, 950), 2);
        LayoutBlock orphan = LayoutBlock.table(
                "| 头晕 | 神经内科 |\n| --- | --- |",
                1, new LayoutBlock.BBox(80, 70, 520, 140), 2);

        List<LayoutBlock> merged = CrossPageTableMerger.merge(List.of(t0, orphan), PAGE_HEIGHT);

        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).markdown()).isEqualTo(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |\n| 头晕 | 神经内科 |");
    }

    @Test
    @DisplayName("轨 B 缺失坐标或垂直未贴边 → 拒绝合并（宁可漏并，绝不误并）")
    void rejectsHeadlessMergeWithoutValidContiguousBBox() {
        LayoutBlock t0NoBox = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |", 0, null, 2);
        LayoutBlock t1NoBox = LayoutBlock.table(
                "| 咳嗽 | 呼吸内科 |\n| --- | --- |\n| 腹痛 | 消化内科 |", 1, null, 2);
        assertThat(CrossPageTableMerger.merge(List.of(t0NoBox, t1NoBox), PAGE_HEIGHT)).hasSize(2);

        LayoutBlock t0Mid = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 200, 520, 450), 2);
        LayoutBlock t1Low = LayoutBlock.table(
                "| 咳嗽 | 呼吸内科 |\n| --- | --- |\n| 腹痛 | 消化内科 |",
                1, new LayoutBlock.BBox(80, 500, 520, 700), 2);
        assertThat(CrossPageTableMerger.merge(List.of(t0Mid, t1Low), PAGE_HEIGHT)).hasSize(2);
    }

    @Test
    @DisplayName("闸 ② 列数硬门槛：列数不同一律拒绝合并（即使页码连续、坐标贴边）")
    void rejectsColumnCountMismatch() {
        LayoutBlock t0 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 620, 520, 940), 2);
        LayoutBlock t1 = LayoutBlock.table(
                "| 症状 | 科室 | 备注 |\n| --- | --- | --- |\n| 咳嗽 | 呼吸内科 | 发热 |",
                1, new LayoutBlock.BBox(80, 80, 520, 280), 3);

        assertThat(CrossPageTableMerger.merge(List.of(t0, t1), PAGE_HEIGHT)).hasSize(2);
    }

    @Test
    @DisplayName("跳过 HEADER/FOOTER 不阻断合并且保留原位；遇到 TITLE/TEXT 立刻断开")
    void skipsHeaderFooterAndBlocksOnTitleOrText() {
        LayoutBlock t0 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 650, 520, 920), 2);
        LayoutBlock footer = LayoutBlock.of(LayoutBlock.BlockType.FOOTER, "第 1 页", 0);
        LayoutBlock header = LayoutBlock.of(LayoutBlock.BlockType.HEADER, "导诊手册", 1);
        LayoutBlock t1 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 咳嗽 | 呼吸内科 |",
                1, new LayoutBlock.BBox(80, 80, 520, 240), 2);

        List<LayoutBlock> merged = CrossPageTableMerger.merge(List.of(t0, footer, header, t1), PAGE_HEIGHT);
        assertThat(merged).extracting(LayoutBlock::type).containsExactly(
                LayoutBlock.BlockType.TABLE, LayoutBlock.BlockType.FOOTER, LayoutBlock.BlockType.HEADER);
        assertThat(merged.get(0).markdown()).contains("胸闷", "咳嗽");

        LayoutBlock t2 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 腹痛 | 消化内科 |",
                2, new LayoutBlock.BBox(80, 80, 520, 240), 2);
        LayoutBlock title = LayoutBlock.title("下一节", 2);
        List<LayoutBlock> blocked = CrossPageTableMerger.merge(List.of(t0, title, t2), PAGE_HEIGHT);
        assertThat(blocked).hasSize(3);
    }

    @Test
    @DisplayName("闸 ④ 3 页链式合并：锁死首表表头，滚动更新 endPage 与 endBbox")
    void chainsThreePageTableMerge() {
        LayoutBlock p0 = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(80, 650, 520, 940), 2);
        LayoutBlock p1 = LayoutBlock.table(
                "| 咳嗽 | 呼吸内科 |\n| --- | --- |\n| 气喘 | 呼吸内科 |",
                1, new LayoutBlock.BBox(80, 60, 520, 930), 2);
        LayoutBlock p2 = LayoutBlock.table(
                "| 腹痛 | 消化内科 |\n| --- | --- |\n| 恶心 | 消化内科 |",
                2, new LayoutBlock.BBox(80, 70, 520, 300), 2);

        List<LayoutBlock> merged = CrossPageTableMerger.merge(List.of(p0, p1, p2), PAGE_HEIGHT);

        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).pageNum()).isZero();
        assertThat(merged.get(0).effectiveEndPage()).isEqualTo(2);
        assertThat(merged.get(0).effectiveEndBbox()).isEqualTo(p2.bbox());
        assertThat(merged.get(0).markdown()).isEqualTo(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |\n| 咳嗽 | 呼吸内科 |\n| 气喘 | 呼吸内科 |\n| 腹痛 | 消化内科 |\n| 恶心 | 消化内科 |");
    }

    @Test
    @DisplayName("轨 A 防双栏误并：即使表头哈希相同，左右不对齐也不合并")
    void rejectsTrackADualColumnMismatch() {
        LayoutBlock left = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |",
                0, new LayoutBlock.BBox(40, 600, 260, 900), 2);
        LayoutBlock right = LayoutBlock.table(
                "| 症状 | 科室 |\n| --- | --- |\n| 咳嗽 | 呼吸内科 |",
                1, new LayoutBlock.BBox(320, 80, 540, 260), 2);

        assertThat(CrossPageTableMerger.merge(List.of(left, right), PAGE_HEIGHT)).hasSize(2);
    }

    @Test
    @DisplayName("docx（pageNum 恒为 0）：仅在表头哈希一致且列数相同时走轨 A，无表头不盲并")
    void handlesDocxZeroPageNumConservatively() {
        LayoutBlock d0 = LayoutBlock.table("| 症状 | 科室 |\n| --- | --- |\n| 胸闷 | 心血管内科 |", 0, null, 2);
        LayoutBlock d1Same = LayoutBlock.table("| 症状 | 科室 |\n| --- | --- |\n| 咳嗽 | 呼吸内科 |", 0, null, 2);
        LayoutBlock d1Diff = LayoutBlock.table("| 咳嗽 | 呼吸内科 |\n| --- | --- |\n| 腹痛 | 消化内科 |", 0, null, 2);

        assertThat(CrossPageTableMerger.merge(List.of(d0, d1Same), Map.of())).hasSize(1);
        assertThat(CrossPageTableMerger.merge(List.of(d0, d1Diff), Map.of())).hasSize(2);
    }

    @Test
    @DisplayName("服务端已合并的单表块内部若残留跨页重复表头行 → 按 headerHash 精确剔除")
    void stripsRepeatedHeaderRowsInsideSingleTableBlock() {
        String md = """
                | 常见症状 | 推荐首诊科室 | 提示要点 |
                | --- | --- | --- |
                | 1-1 胸闷 | 心血管内科 | 压榨感 |
                | 常见症状 | 推荐首诊科室 | 提示要点 |
                | 2-1 咳嗽 | 呼吸内科 | 持续发热 |
                | 常见症状 | 推荐首诊科室 | 提示要点 |
                | 3-1 头痛 | 神经内科 | 畏光 |""";
        LayoutBlock single = LayoutBlock.table(md, 0, null, 3);

        List<LayoutBlock> result = CrossPageTableMerger.merge(List.of(single));

        assertThat(result).hasSize(1);
        MarkdownTable parsed = MarkdownTable.parse(result.get(0).markdown());
        assertThat(parsed.dataRows()).hasSize(3);
        assertThat(parsed.dataRows()).allSatisfy(row -> assertThat(row.get(0)).doesNotContain("常见症状"));
    }
}
