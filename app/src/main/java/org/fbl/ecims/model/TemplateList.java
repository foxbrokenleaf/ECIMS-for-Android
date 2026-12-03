package org.fbl.ecims.model;

import java.util.ArrayList;
import java.util.List;

/** 标签模板列表：{count, results}，不分页。 */
public class TemplateList {

    public int count;
    public List<LabelTemplate> results;

    public List<LabelTemplate> resultsOrEmpty() {
        return results == null ? new ArrayList<>() : results;
    }
}
