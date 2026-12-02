package org.fbl.ecims.model;

import java.util.ArrayList;
import java.util.List;

/** 品类接口响应：{count, results}，不分页。 */
public class CategoryList {

    public int count;
    public List<Category> results;

    public List<Category> resultsOrEmpty() {
        return results == null ? new ArrayList<>() : results;
    }
}
