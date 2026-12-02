package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** 分页结构：{count, page, pages, page_size, results}。 */
public class Page<T> {

    public int count;
    public int page;
    public int pages;

    @SerializedName("page_size")
    public int pageSize;

    public List<T> results;

    public Page() {
        this.results = new ArrayList<>();
    }

    public Page(int count, int page, int pages, int pageSize, List<T> results) {
        this.count = count;
        this.page = page;
        this.pages = pages;
        this.pageSize = pageSize;
        this.results = results == null ? new ArrayList<>() : results;
    }

    public boolean hasNext() {
        return page < pages;
    }

    public boolean isEmpty() {
        return results == null || results.isEmpty();
    }
}
