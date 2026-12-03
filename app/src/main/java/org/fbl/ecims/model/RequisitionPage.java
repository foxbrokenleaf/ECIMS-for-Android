package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** 申请列表响应：分页结构 + kind/title/statuses。 */
public class RequisitionPage {

    public int count;
    public int page;
    public int pages;

    @SerializedName("page_size")
    public int pageSize;

    public List<Requisition> results;

    public String kind;
    public String title;
    public List<StatusOption> statuses;

    public List<Requisition> resultsOrEmpty() {
        return results == null ? new ArrayList<>() : results;
    }

    public boolean hasNext() {
        return page < pages;
    }

    public static class StatusOption {
        public String value;
        public String label;
    }
}
