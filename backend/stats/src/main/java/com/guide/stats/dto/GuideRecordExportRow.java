package com.guide.stats.dto;

import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.annotation.write.style.ColumnWidth;
import com.alibaba.excel.annotation.write.style.ContentRowHeight;
import com.alibaba.excel.annotation.write.style.HeadRowHeight;
import lombok.Getter;
import lombok.Setter;

/**
 * 导诊记录 Excel 导出行模型（与管理端看板列表口径对齐，共 7 列）。
 */
@Getter
@Setter
@HeadRowHeight(24)
@ContentRowHeight(20)
public class GuideRecordExportRow {

    @ExcelProperty("时间")
    @ColumnWidth(20)
    private String time;

    @ExcelProperty("主诉摘要")
    @ColumnWidth(44)
    private String complaint;

    @ExcelProperty("推荐科室")
    @ColumnWidth(18)
    private String recDept;

    @ExcelProperty("置信度")
    @ColumnWidth(12)
    private String confidence;

    @ExcelProperty("实际科室")
    @ColumnWidth(18)
    private String actualDept;

    @ExcelProperty("挂号方式")
    @ColumnWidth(14)
    private String registerSource;

    @ExcelProperty("结果")
    @ColumnWidth(14)
    private String result;
}
