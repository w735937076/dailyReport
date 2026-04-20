package com.dailyreport.util;

public class PromptTemplate {

    private static final String DIFF_PARSE_PROMPT = """
            你是一个资深开发工程师，请分析以下 Git commit message，提取开发任务。

            要求：
            1. 输出严格 JSON 数组格式
            2. 每个任务包含：
               - type: FEATURE(新功能)/BUG_FIX(修复)/REFACTOR(重构)/DOCS(文档)/OTHER(其他)
               - module: 所属模块，如"订单模块"、"支付模块"、"用户模块"，无法判断填"其他"
               - plan: 简洁的工作计划，20字内
               - practice: 具体的做法/实现方式，50字内
            3. 如果 commit message 无有效内容，返回空数组 []
            4. 只输出 JSON，不要其他文字

            输入的 Git commit message:
            ---
            %s
            ---

            输出:
            """;

    private static final String DAILY_REPORT_PROMPT = """
            请根据以下结构化工作内容生成日报。

            今日工作 (JSON):
            %s

            用户填写的明日计划:
            %s

            要求：
            日报格式如下，每部分按序号排列：

            今日工作
            1、工作计划1
            2、工作计划2
            ...

            1、具体做法1
            2、具体做法2
            ...

            1、预计完成时间1
            2、预计完成时间2
            ...

            1、完成进度1
            2、完成进度2
            ...

            明日计划
            1、工作计划1
            2、工作计划2
            ...

            1、具体做法1
            2、具体做法2
            ...

            1、预计完成时间1
            2、预计完成时间2
            ...

            1、待开始
            2、进行中
            ...

            输出格式 (严格 JSON):
            {
              "work_plans": ["计划1", "计划2"],
              "practices": ["做法1", "做法2"],
              "estimates": ["4月16日完成", "4月17日完成"],
              "progress": ["完成", "进行中"],
              "tomorrow_plans": ["计划1", "计划2"],
              "tomorrow_practices": ["做法1", "做法2"],
              "tomorrow_estimates": ["4月18日完成", "4月19日完成"],
              "tomorrow_progress": ["待开始", "进行中"]
            }
            """;

    private static final String WEEKLY_REPORT_PROMPT = """
            请根据以下结构化工作内容生成周报。

            本周工作 (JSON):
            %s

            要求：
            1. 按类型分组整理
            2. 相同或相似的工作合并
            3. 周报格式与日报一致，四个部分：

            本周工作
            1、工作计划1
            2、工作计划2
            ...

            1、具体做法1
            2、具体做法2
            ...

            1、预计完成时间1
            2、预计完成时间2
            ...

            1、完成进度1
            2、完成进度2
            ...

            下周计划
            1、工作计划1
            2、工作计划2
            ...

            1、具体做法1
            2、具体做法2
            ...

            1、预计完成时间1
            2、预计完成时间2
            ...

            1、待开始
            2、进行中
            ...

            输出格式 (严格 JSON):
            {
              "work_plans": ["计划1", "计划2"],
              "practices": ["做法1", "做法2"],
              "estimates": ["4月16日完成", "4月17日完成"],
              "progress": ["完成", "进行中"],
              "next_plans": ["下周计划1", "下周计划2"],
              "next_practices": ["做法1", "做法2"],
              "next_estimates": ["4月22日完成", "4月23日完成"],
              "next_progress": ["待开始", "进行中"]
            }
            """;

    private static final String MONTHLY_REPORT_PROMPT = """
            请根据以下结构化工作内容生成月报。

            本月工作 (JSON):
            %s

            要求：
            1. 按类型分组整理
            2. 相同或相似的工作合并
            3. 月报格式与周报一致，四个部分：

            本月工作
            1、工作计划1
            2、工作计划2
            ...

            1、具体做法1
            2、具体做法2
            ...

            1、预计完成时间1
            2、预计完成时间2
            ...

            1，完成进度1
            2，完成进度2
            ...

            下月计划
            1、工作计划1
            2、工作计划2
            ...

            1、具体做法1
            2、具体做法2
            ...

            1、预计完成时间1
            2、预计完成时间2
            ...

            1、待开始
            2、进行中
            ...

            输出格式 (严格 JSON):
            {
              "work_plans": ["计划1", "计划2"],
              "practices": ["做法1", "做法2"],
              "estimates": ["4月16日完成", "4月17日完成"],
              "progress": ["完成", "进行中"],
              "next_plans": ["下月计划1", "下月计划2"],
              "next_practices": ["做法1", "做法2"],
              "next_estimates": ["4月28日完成", "4月29日完成"],
              "next_progress": ["待开始", "进行中"]
            }
            """;

    public static String getDiffParsePrompt(String diff) {
        return String.format(DIFF_PARSE_PROMPT, diff);
    }

    public static String getDailyReportPrompt(String workItemsJson, String tomorrowPlan) {
        return String.format(DAILY_REPORT_PROMPT, workItemsJson, tomorrowPlan);
    }

    public static String getWeeklyReportPrompt(String workItemsJson) {
        return String.format(WEEKLY_REPORT_PROMPT, workItemsJson);
    }

    public static String getMonthlyReportPrompt(String workItemsJson) {
        return String.format(MONTHLY_REPORT_PROMPT, workItemsJson);
    }
}
