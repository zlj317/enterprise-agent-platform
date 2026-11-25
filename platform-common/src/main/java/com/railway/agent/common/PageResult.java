package com.railway.agent.common;

import java.util.List;

/**
 * 所有分页列表接口共用的不可变分页模型。
 *
 * @param records 当前页记录，字段结构由具体资源契约决定
 * @param total 分页前符合筛选条件的总记录数
 * @param page 规范化后的一基页码
 * @param size 规范化后的单页记录数
 */
public record PageResult<T>(List<T> records, long total, int page, int size) {
    /** 规范化页码和页大小，防止负值以及无界查询拖垮数据库。 */
    public static <T> PageResult<T> of(List<T> records, long total, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 500);
        return new PageResult<>(records, total, safePage, safeSize);
    }
}
