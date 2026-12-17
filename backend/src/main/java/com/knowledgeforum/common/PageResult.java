package com.knowledgeforum.common;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 分页结果：{@code { records, total, page, size, pages }}。
 *
 * <p>项目没有使用 MyBatis-Plus 的分页插件（离线环境缺少 jsqlparser），
 * 而是在查询时手写 count + LIMIT/OFFSET，再由该对象封装分页元数据。</p>
 *
 * @param <T> 记录类型
 */
@Data
@NoArgsConstructor
public class PageResult<T> {

    /** 当前页记录列表 */
    private List<T> records;

    /** 满足条件的总记录数 */
    private long total;

    /** 当前页码，从 1 开始 */
    private int page;

    /** 每页大小 */
    private int size;

    /** 总页数，由构造器根据 total 和 size 计算得出 */
    private long pages;

    /**
     * 构造分页结果并自动计算总页数。
     *
     * @param records 当前页记录
     * @param total   总记录数
     * @param page    当前页码
     * @param size    每页大小；小于等于 0 时 pages 记为 0
     */
    public PageResult(List<T> records, long total, int page, int size) {
        this.records = records;
        this.total = total;
        this.page = page;
        this.size = size;
        this.pages = size <= 0 ? 0 : (total + size - 1) / size;
    }
}
