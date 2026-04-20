package com.dailyreport.service;

import com.dailyreport.config.AppConfig;
import com.dailyreport.domain.GitCommitLog;
import com.dailyreport.domain.WorkItem;
import com.dailyreport.mapper.WorkItemMapper;
import com.dailyreport.util.PromptTemplate;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class AiParseService {

    @Autowired
    private AppConfig appConfig;

    @Autowired
    private WorkItemMapper workItemMapper;

    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static final int MAX_RETRIES = 3;
    private static final int RETRY_DELAY_MS = 1000;

    public int parseUnparsedCommits(List<GitCommitLog> commits) {
        int count = 0;
        for (GitCommitLog commit : commits) {
            try {
                if (parseSingleCommit(commit)) {
                    count++;
                }
            } catch (Exception e) {
                log.error("解析 commit {} 失败: {}", commit.getCommitId(), e.getMessage());
            }
        }
        return count;
    }

    public boolean parseSingleCommit(GitCommitLog commit) {
        String message = commit.getMessage();
        if (message == null || message.isBlank()) {
            log.debug("Commit {} 无 message 内容，跳过", commit.getCommitId());
            return false;
        }

        try {
            List<WorkItem> items = callAiParse(message);

            // 保存工作项
            LocalDate workDate = commit.getCommitTime().toLocalDate();
            for (WorkItem item : items) {
                item.setCommitId(commit.getCommitId());
                item.setRepoName(commit.getRepoName());
                item.setWorkDate(workDate);
                workItemMapper.insert(item);
            }

            return !items.isEmpty();
        } catch (Exception e) {
            log.error("AI 解析 commit {} 失败: {}", commit.getCommitId(), e.getMessage());
            return false;
        }
    }

    private List<WorkItem> callAiParse(String message) throws Exception {
        String prompt = PromptTemplate.getDiffParsePrompt(message);
        log.debug("调用 AI 解析 message，长度: {}", message.length());

        for (int retry = 0; retry < MAX_RETRIES; retry++) {
            try {
                String response = callMinimax(prompt);
                log.debug("AI 响应长度: {}, 内容预览: {}", response.length(),
                    response.length() > 200 ? response.substring(0, 200) + "..." : response);
                return parseWorkItemsResponse(response, message);
            } catch (Exception e) {
                log.error("AI 调用失败 (retry {}/{}): {}", retry + 1, MAX_RETRIES, e.getMessage());
                if (retry == MAX_RETRIES - 1) {
                    throw e;
                }
                Thread.sleep(RETRY_DELAY_MS * (retry + 1));
            }
        }
        return new ArrayList<>();
    }

    private String callMinimax(String prompt) throws Exception {
        AppConfig.AiConfig aiConfig = appConfig.getAi();

        System.out.println("===== AI 调用开始 =====");
        System.out.println("API URL: " + aiConfig.getBaseUrl());
        System.out.println("Model: " + aiConfig.getModel());

        MinimaxRequest request = new MinimaxRequest();
        request.setModel(aiConfig.getModel());

        MinimaxMessage message = new MinimaxMessage();
        message.setRole("user");
        message.setContent(prompt);
        request.setMessages(List.of(message));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + aiConfig.getApiKey());

        HttpEntity<MinimaxRequest> entity = new HttpEntity<>(request, headers);

        String url = aiConfig.getBaseUrl() + "/text/chatcompletion_v2";
        System.out.println("完整 URL: " + url);

        try {
            System.out.println("===== 开始请求 MiniMax =====");
            ResponseEntity<String> response = restTemplate.exchange(
                    url, HttpMethod.POST, entity, String.class);
            System.out.println("===== 请求完成，状态: " + response.getStatusCode() + " =====");

            System.out.println("响应 body 长度: " + (response.getBody() != null ? response.getBody().length() : 0));
            System.out.println("响应 body: " + response.getBody());

            if (response.getBody() != null) {
                // 解析简化的响应结构
                try {
                    Map<String, Object> respMap = objectMapper.readValue(
                        response.getBody(), new TypeReference<Map<String, Object>>() {});

                    List<Map<String, Object>> choices = (List<Map<String, Object>>) respMap.get("choices");
                    if (choices != null && !choices.isEmpty()) {
                        Map<String, Object> choice = choices.get(0);
                        Map<String, Object> msg = (Map<String, Object>) choice.get("message");
                        if (msg != null) {
                            String content = (String) msg.get("content");
                            System.out.println("===== AI 调用成功，返回内容长度: " + content.length() + " =====");
                            return content;
                        }
                    }
                } catch (Exception e) {
                    System.out.println("解析响应失败: " + e.getMessage());
                    log.warn("解析 MiniMax 响应失败: {}", e.getMessage());
                }
            }

            throw new RuntimeException("MiniMax API 返回为空或解析失败");
        } catch (Exception e) {
            System.out.println("===== AI 调用失败: " + e.getMessage() + " =====");
            log.error("MiniMax API 调用失败: {}", e.getMessage());
            throw e;
        }
    }

    private List<WorkItem> parseWorkItemsResponse(String response, String originalMessage) {
        List<WorkItem> items = new ArrayList<>();

        try {
            // 尝试提取 JSON 数组
            String jsonStr = extractJson(response);
            log.debug("提取的 JSON: {}", jsonStr);

            List<Map<String, Object>> parsed = objectMapper.readValue(
                    jsonStr, new TypeReference<List<Map<String, Object>>>() {});

            log.debug("解析到 {} 个工作项", parsed.size());

            for (Map<String, Object> item : parsed) {
                WorkItem workItem = new WorkItem();
                workItem.setType((String) item.getOrDefault("type", "OTHER"));
                workItem.setModule((String) item.getOrDefault("module", "其他"));
                workItem.setPlan((String) item.getOrDefault("plan", ""));
                workItem.setPractice((String) item.getOrDefault("practice", ""));
                workItem.setConfidence(new BigDecimal("0.80"));
                workItem.setAiRawResponse(response);
                items.add(workItem);
            }
        } catch (JsonProcessingException e) {
            log.warn("解析 AI 响应失败: {}", e.getMessage());
            log.warn("AI 原始响应: {}", response);
            // 返回一个默认的 OTHER 项
            WorkItem workItem = new WorkItem();
            workItem.setType("OTHER");
            workItem.setModule("其他");
            workItem.setPlan("AI 解析失败，请手动确认");
            workItem.setPractice("未知");
            workItem.setConfidence(new BigDecimal("0.00"));
            workItem.setAiRawResponse(response);
            items.add(workItem);
        }

        return items;
    }

    private String extractJson(String response) {
        // 移除 markdown 代码块标记
        String cleaned = response.replaceAll("```json\\s*", "").replaceAll("```\\s*", "").trim();

        // 尝试找到 JSON 数组的开始和结束
        int arrayStart = cleaned.indexOf('[');
        int arrayEnd = cleaned.lastIndexOf(']');

        // 尝试找到 JSON 对象的开始和结束
        int objStart = cleaned.indexOf('{');
        int objEnd = cleaned.lastIndexOf('}');

        // 如果数组在对象之前，且数组更完整，使用数组
        if (arrayStart >= 0 && arrayEnd > arrayStart) {
            if (objStart < 0 || arrayStart < objStart) {
                return cleaned.substring(arrayStart, arrayEnd + 1);
            }
        }

        // 使用对象
        if (objStart >= 0 && objEnd > objStart) {
            return cleaned.substring(objStart, objEnd + 1);
        }

        System.out.println("无法提取 JSON，原始内容: " + response);
        return "{}";
    }

    public String generateDailyReport(List<WorkItem> workItems, String tomorrowPlan) throws Exception {
        String workItemsJson = objectMapper.writeValueAsString(workItems);
        String prompt = PromptTemplate.getDailyReportPrompt(workItemsJson, tomorrowPlan);

        for (int retry = 0; retry < MAX_RETRIES; retry++) {
            try {
                String response = callMinimax(prompt);
                return extractJsonResponse(response);
            } catch (Exception e) {
                if (retry == MAX_RETRIES - 1) {
                    throw e;
                }
                Thread.sleep(RETRY_DELAY_MS * (retry + 1));
            }
        }

        return "{}";
    }

    public String generateWeeklyReport(List<WorkItem> workItems) throws Exception {
        String workItemsJson = objectMapper.writeValueAsString(workItems);
        String prompt = PromptTemplate.getWeeklyReportPrompt(workItemsJson);

        for (int retry = 0; retry < MAX_RETRIES; retry++) {
            try {
                String response = callMinimax(prompt);
                // 周报直接返回 AI 生成的文本内容
                return formatWeeklyReportTxt(response);
            } catch (Exception e) {
                if (retry == MAX_RETRIES - 1) {
                    throw e;
                }
                Thread.sleep(RETRY_DELAY_MS * (retry + 1));
            }
        }

        return "{}";
    }

    private String formatWeeklyReportTxt(String aiContent) {
        try {
            String jsonStr = extractJson(aiContent);
            System.out.println("提取的周报 JSON: " + jsonStr);
            Map<String, Object> data = objectMapper.readValue(jsonStr, Map.class);
            StringBuilder sb = new StringBuilder();

            sb.append("本周工作\n");
            sb.append("=".repeat(50)).append("\n\n");

            // 工作计划
            sb.append("【工作计划】\n");
            List<String> workPlans = (List<String>) data.getOrDefault("work_plans", new ArrayList<>());
            for (int i = 0; i < workPlans.size(); i++) {
                sb.append(i + 1).append("、").append(workPlans.get(i)).append("\n");
            }
            sb.append("\n");

            // 具体做法
            sb.append("【具体做法】\n");
            List<String> practices = (List<String>) data.getOrDefault("practices", new ArrayList<>());
            for (int i = 0; i < practices.size(); i++) {
                sb.append(i + 1).append("、").append(practices.get(i)).append("\n");
            }
            sb.append("\n");

            // 预计完成时间
            sb.append("【预计完成时间】\n");
            List<String> estimates = (List<String>) data.getOrDefault("estimates", new ArrayList<>());
            for (int i = 0; i < estimates.size(); i++) {
                sb.append(i + 1).append("、").append(estimates.get(i)).append("\n");
            }
            sb.append("\n");

            // 完成进度
            sb.append("【完成进度】\n");
            List<String> progress = (List<String>) data.getOrDefault("progress", new ArrayList<>());
            for (int i = 0; i < progress.size(); i++) {
                sb.append(i + 1).append("、").append(progress.get(i)).append("\n");
            }
            sb.append("\n");

            // 下周计划
            sb.append("下周计划\n");
            sb.append("-".repeat(30)).append("\n");

            sb.append("【工作计划】\n");
            List<String> nextPlans = (List<String>) data.getOrDefault("next_plans", new ArrayList<>());
            for (int i = 0; i < nextPlans.size(); i++) {
                sb.append(i + 1).append("、").append(nextPlans.get(i)).append("\n");
            }
            sb.append("\n");

            sb.append("【具体做法】\n");
            List<String> nextPractices = (List<String>) data.getOrDefault("next_practices", new ArrayList<>());
            for (int i = 0; i < nextPractices.size(); i++) {
                sb.append(i + 1).append("、").append(nextPractices.get(i)).append("\n");
            }
            sb.append("\n");

            sb.append("【预计完成时间】\n");
            List<String> nextEstimates = (List<String>) data.getOrDefault("next_estimates", new ArrayList<>());
            for (int i = 0; i < nextEstimates.size(); i++) {
                sb.append(i + 1).append("、").append(nextEstimates.get(i)).append("\n");
            }
            sb.append("\n");

            sb.append("【完成进度】\n");
            List<String> nextProgress = (List<String>) data.getOrDefault("next_progress", new ArrayList<>());
            for (int i = 0; i < nextProgress.size(); i++) {
                sb.append(i + 1).append("、").append(nextProgress.get(i)).append("\n");
            }

            return sb.toString();
        } catch (Exception e) {
            System.out.println("格式化周报失败: " + e.getMessage());
            System.out.println("原始内容: " + aiContent);
            log.warn("格式化周报失败: {}", e.getMessage());
            return aiContent;
        }
    }

    public String generateMonthlyReport(List<WorkItem> workItems) throws Exception {
        String workItemsJson = objectMapper.writeValueAsString(workItems);
        String prompt = PromptTemplate.getMonthlyReportPrompt(workItemsJson);

        for (int retry = 0; retry < MAX_RETRIES; retry++) {
            try {
                String response = callMinimax(prompt);
                return formatMonthlyReportTxt(response);
            } catch (Exception e) {
                if (retry == MAX_RETRIES - 1) {
                    throw e;
                }
                Thread.sleep(RETRY_DELAY_MS * (retry + 1));
            }
        }

        return "{}";
    }

    private String formatMonthlyReportTxt(String aiContent) {
        try {
            String jsonStr = extractJson(aiContent);
            System.out.println("提取的月报 JSON: " + jsonStr);
            Map<String, Object> data = objectMapper.readValue(jsonStr, Map.class);
            StringBuilder sb = new StringBuilder();

            sb.append("本月工作\n");
            sb.append("=".repeat(50)).append("\n\n");

            // 工作计划
            sb.append("【工作计划】\n");
            List<String> workPlans = (List<String>) data.getOrDefault("work_plans", new ArrayList<>());
            for (int i = 0; i < workPlans.size(); i++) {
                sb.append(i + 1).append("、").append(workPlans.get(i)).append("\n");
            }
            sb.append("\n");

            // 具体做法
            sb.append("【具体做法】\n");
            List<String> practices = (List<String>) data.getOrDefault("practices", new ArrayList<>());
            for (int i = 0; i < practices.size(); i++) {
                sb.append(i + 1).append("、").append(practices.get(i)).append("\n");
            }
            sb.append("\n");

            // 预计完成时间
            sb.append("【预计完成时间】\n");
            List<String> estimates = (List<String>) data.getOrDefault("estimates", new ArrayList<>());
            for (int i = 0; i < estimates.size(); i++) {
                sb.append(i + 1).append("、").append(estimates.get(i)).append("\n");
            }
            sb.append("\n");

            // 完成进度
            sb.append("【完成进度】\n");
            List<String> progress = (List<String>) data.getOrDefault("progress", new ArrayList<>());
            for (int i = 0; i < progress.size(); i++) {
                sb.append(i + 1).append("、").append(progress.get(i)).append("\n");
            }
            sb.append("\n");

            // 下月计划
            sb.append("下月计划\n");
            sb.append("-".repeat(30)).append("\n");

            sb.append("【工作计划】\n");
            List<String> nextPlans = (List<String>) data.getOrDefault("next_plans", new ArrayList<>());
            for (int i = 0; i < nextPlans.size(); i++) {
                sb.append(i + 1).append("、").append(nextPlans.get(i)).append("\n");
            }
            sb.append("\n");

            sb.append("【具体做法】\n");
            List<String> nextPractices = (List<String>) data.getOrDefault("next_practices", new ArrayList<>());
            for (int i = 0; i < nextPractices.size(); i++) {
                sb.append(i + 1).append("、").append(nextPractices.get(i)).append("\n");
            }
            sb.append("\n");

            sb.append("【预计完成时间】\n");
            List<String> nextEstimates = (List<String>) data.getOrDefault("next_estimates", new ArrayList<>());
            for (int i = 0; i < nextEstimates.size(); i++) {
                sb.append(i + 1).append("、").append(nextEstimates.get(i)).append("\n");
            }
            sb.append("\n");

            sb.append("【完成进度】\n");
            List<String> nextProgress = (List<String>) data.getOrDefault("next_progress", new ArrayList<>());
            for (int i = 0; i < nextProgress.size(); i++) {
                sb.append(i + 1).append("、").append(nextProgress.get(i)).append("\n");
            }

            return sb.toString();
        } catch (Exception e) {
            System.out.println("格式化月报失败: " + e.getMessage());
            System.out.println("原始内容: " + aiContent);
            log.warn("格式化月报失败: {}", e.getMessage());
            return aiContent;
        }
    }

    private String extractJsonResponse(String response) {
        int start = response.indexOf('{');
        int end = response.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return response.substring(start, end + 1);
        }
        return "{}";
    }

    // Minimax API 请求/响应类
    @Data
    public static class MinimaxRequest {
        private String model;
        private List<MinimaxMessage> messages;
    }

    @Data
    public static class MinimaxMessage {
        private String role;
        private String content;
    }

    @Data
    public static class MinimaxResponse {
        private List<MinimaxChoice> choices;

        @Data
        public static class MinimaxChoice {
            private MinimaxMessage message;
        }
    }
}
