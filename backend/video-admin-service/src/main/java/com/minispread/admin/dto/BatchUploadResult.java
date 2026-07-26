package com.minispread.admin.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量上传结果
 */
public class BatchUploadResult {

    private int total;
    private int success;
    private List<Failure> failures;

    public BatchUploadResult() {
        this.failures = new ArrayList<>();
    }

    public int getTotal() { return total; }
    public void setTotal(int total) { this.total = total; }

    public int getSuccess() { return success; }
    public void setSuccess(int success) { this.success = success; }

    public List<Failure> getFailures() { return failures; }
    public void setFailures(List<Failure> failures) { this.failures = failures; }

    public void addFailure(int line, String title, String reason) {
        this.failures.add(new Failure(line, title, reason));
    }

    /**
     * 单条失败记录
     */
    public static class Failure {
        private int line;
        private String title;
        private String reason;

        public Failure() {}

        public Failure(int line, String title, String reason) {
            this.line = line;
            this.title = title;
            this.reason = reason;
        }

        public int getLine() { return line; }
        public void setLine(int line) { this.line = line; }

        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }

        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }
}
