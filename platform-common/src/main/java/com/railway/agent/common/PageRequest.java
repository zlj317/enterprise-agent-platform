package com.railway.agent.common;

/**
 * 规范化分页入参。
 *
 * @param page 一基页码，最小值为 1
 * @param size 单页记录数，最小值为 1，最大值为 maxSize
 */
public record PageRequest(int page, int size) {
    /** 将客户端分页参数限制在安全范围内，避免负 OFFSET 或超大结果集。 */
    public static PageRequest normalize(int page, int size, int maxSize) {
        int safeMax = Math.max(maxSize, 1);
        return new PageRequest(Math.max(page, 1), Math.min(Math.max(size, 1), safeMax));
    }

    /** 返回从零开始的数据库 OFFSET。 */
    public long offset() {
        return (long) (page - 1) * size;
    }
}
