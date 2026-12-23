package com.knowledgeforum.search;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.Setting;
import org.springframework.data.elasticsearch.annotations.WriteTypeHint;

import java.time.LocalDateTime;

/**
 * 帖子搜索索引的专用文档。
 *
 * <p>它刻意不复用 MyBatis 的 {@code Post} 实体：数据库实体包含封面、视频、正文编辑内容等大字段，
 * 而且逻辑删除、计数默认值等规则由 MyBatis 管理。搜索文档只保存检索、排序和防御过滤需要的字段，
 * 展示内容始终回查数据库。关闭自动建索引与类型提示，索引生命周期由 {@code PostSearchService} 统一管理，
 * 避免应用启动或仓库首次写入时在 ES 不可用的情况下擅自联网、也可能覆盖旧 mapping。</p>
 */
@Document(indexName = PostSearchDocument.INDEX_NAME, createIndex = false,
        writeTypeHint = WriteTypeHint.FALSE, storeIdInSource = false)
@Setting(settingPath = "elasticsearch/post-index-settings.json")
@Data
@NoArgsConstructor
public class PostSearchDocument {

    /** 本服务独占的索引名；所有索引级操作都只通过这个类型对应的 Spring Data 元数据定位。 */
    public static final String INDEX_NAME = "knowledge_forum_posts_v1";

    /** 索引端自定义分析器：standard 分词后保留单字与 bigram，单汉字查询也能命中。 */
    public static final String INDEX_ANALYZER = "knowledge_forum_cjk_index";
    /** 查询端使用内置 cjk 分词器。 */
    public static final String SEARCH_ANALYZER = "cjk";
    public static final String DATE_PATTERN = "yyyy-MM-dd HH:mm:ss";
    public static final String DATE_FORMAT = DATE_PATTERN + "||strict_date_optional_time||epoch_millis";

    /**
     * Elasticsearch 的 {@code _id}。单独用字符串保存，避免数值型 @Id 与排序字段 {@code id} 混用；
     * 仓库的泛型 ID 因此也是 String，而在文档中仍有一个映射为 long 的 {@code id} 供 tie-breaker 排序。
     */
    @Id
    private String documentId;

    @Field(name = "id", type = FieldType.Long)
    private Long postId;

    @Field(type = FieldType.Long, storeNullValue = true)
    private Long userId;

    @Field(type = FieldType.Text, analyzer = INDEX_ANALYZER, searchAnalyzer = SEARCH_ANALYZER)
    private String title;

    @Field(type = FieldType.Text, analyzer = INDEX_ANALYZER, searchAnalyzer = SEARCH_ANALYZER)
    private String summary;

    @Field(type = FieldType.Text, analyzer = INDEX_ANALYZER, searchAnalyzer = SEARCH_ANALYZER)
    private String content;

    @Field(type = FieldType.Keyword)
    private String category;

    @Field(type = FieldType.Boolean)
    private Boolean pinned;

    @Field(type = FieldType.Long)
    private Long likeCount;

    @Field(type = FieldType.Long)
    private Long commentCount;

    @Field(type = FieldType.Long)
    private Long viewCount;

    /**
     * 数据库中的墙上时间直接映射为 LocalDateTime，并由自定义 pattern 指定与旧索引一致的
     * 空格分隔日期格式。不能用 DateFormat.date_hour_minute_second，它生成的是不含空格的
     * date_hour_minute_second 格式；Spring Data 也无法把 String 当作 date 属性序列化。
     */
    @Field(type = FieldType.Date, format = {}, pattern = DATE_FORMAT,
            storeNullValue = true)
    private LocalDateTime createdAt;

    @Field(type = FieldType.Boolean)
    private Boolean hidden;

    @Field(type = FieldType.Integer)
    private Integer deleted;
}
