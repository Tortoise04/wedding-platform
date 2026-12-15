package com.wedding.common;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

// 分页入参统一收口(R-12 / R-14)。
//
// 以前各列表直接 PageRequest.of(page, size):
//   page < 0 或 size <= 0 会抛 IllegalArgumentException,被全局兜底成 500「系统繁忙」;
//   size 又没有上限,size=100000 一次能拉全量(管理端订单列表尤其危险)。
// 这里统一夹取:page 至少 0,size 落到 1~100,调用方不必各自判边界。
public final class PageUtils {

    // 单页最多返回条数:门户检索 / 商家端 / 管理端共用同一上限
    public static final int MAX_SIZE = 100;

    private PageUtils() {
    }

    // 不带排序的分页:排序由 Repository 方法名或 Specification 里的 orderBy 决定时用
    public static PageRequest of(int page, int size) {
        return of(page, size, Sort.unsorted());
    }

    // 带排序的分页:门户检索把业务排序名映射成 Sort 后传进来
    public static PageRequest of(int page, int size, Sort sort) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_SIZE, Math.max(1, size));
        return sort == null
                ? PageRequest.of(safePage, safeSize)
                : PageRequest.of(safePage, safeSize, sort);
    }
}
