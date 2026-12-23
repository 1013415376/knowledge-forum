package com.knowledgeforum.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.HealthStatus;
import co.elastic.clients.elasticsearch._types.ShardStatistics;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.HitsMetadata;
import co.elastic.clients.elasticsearch.core.search.TotalHits;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.json.JsonData;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.search.PostSearchDocument;
import com.knowledgeforum.search.PostSearchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.RefreshPolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 论坛帖子的全文搜索服务，基于 Spring Data Elasticsearch。
 *
 * <p>索引访问全走官方 Spring Data Elasticsearch/Java Client：{@link PostSearchRepository} 负责单条/批量写入与删除，
 * {@link ElasticsearchOperations} 负责声明式索引映射与索引生命周期；检索用同一套 Spring Data Elasticsearch
 * 自动配置的官方类型化 {@link ElasticsearchClient} 和 {@link SearchRequest}。
 * 直接拿类型化响应是为了读取 Spring Data 高层结果未暴露的 {@code timed_out}，同时显式关闭命中文档的
 * {@code _source} 与允许部分结果；不手写 HTTP、查询 JSON 或响应解析。</p>
 *
 * <p>ES 只保存检索和排序字段；命中 id 按排序顺序回表校验当前可见性并组装数据库最新的帖子与作者信息。
 * ES 不可用、查询异常、分片失败、总数不是精确值或超过安全分页窗口时 {@link #search} 返回 {@code null}
 * 交回调用方走 MySQL LIKE；正常零命中返回非 null 空分页。</p>
 *
 * <p>搜索是旁路能力：写入在事务提交后执行，单条写/删与全量重建在本 JVM 内互斥；ES 的失败只限频记录日志，
 * 绝不回滚已提交的业务或阻断应用启动。单条保存/删除、批量写入都显式使用 {@code WAIT_UNTIL}，
 * 让操作返回后的搜索结果立即可见。</p>
 */
@Service
public class PostSearchService {

    private static final Logger log = LoggerFactory.getLogger(PostSearchService.class);

    /** 保持对同包测试可见的常量入口；实际索引名由文档注解统一声明。 */
    static final String INDEX_NAME = PostSearchDocument.INDEX_NAME;

    private static final String ALL_CATEGORY = "全部";
    private static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_RESULT_WINDOW = 10_000;
    private static final int REINDEX_BATCH_SIZE = 100;
    private static final int VISIBILITY_CHECK_BATCH_SIZE = 500;
    private static final long WARN_INTERVAL_MILLIS = 30_000L;
    private static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(5);
    private static final List<String> TEXT_FIELDS = List.of("title", "summary", "content");
    private static final Map<String, String> REQUIRED_FIELD_TYPES = Map.ofEntries(
            Map.entry("id", "long"),
            Map.entry("userId", "long"),
            Map.entry("title", "text"),
            Map.entry("summary", "text"),
            Map.entry("content", "text"),
            Map.entry("category", "keyword"),
            Map.entry("pinned", "boolean"),
            Map.entry("likeCount", "long"),
            Map.entry("commentCount", "long"),
            Map.entry("viewCount", "long"),
            Map.entry("createdAt", "date"),
            Map.entry("hidden", "boolean"),
            Map.entry("deleted", "integer")
    );

    private final PostMapper postMapper;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;
    private final PostSearchRepository repository;
    private final ElasticsearchOperations operations;
    private final ElasticsearchClient elasticsearchClient;

    /** 串行化索引结构校验/重建、全量重建与单条写删，避免同一 JVM 内旧快照覆盖新文档。 */
    private final Object indexMonitor = new Object();
    private final AtomicLong lastWarnAtMillis = new AtomicLong(0L);

    /**
     * 构造器只注入 Spring 管理的客户端/仓库，不主动发起网络请求；ES 晚启动或暂时不可用不影响后端启动。
     */
    public PostSearchService(PostMapper postMapper, UserMapper userMapper, ObjectMapper objectMapper,
                             PostSearchRepository repository, ElasticsearchOperations operations,
                             ElasticsearchClient elasticsearchClient) {
        this.postMapper = postMapper;
        this.userMapper = userMapper;
        this.objectMapper = objectMapper;
        this.repository = repository;
        this.operations = operations;
        this.elasticsearchClient = elasticsearchClient;
    }

    /**
     * 通过官方 Java Client 读取本地集群健康状态；green/yellow 视为可用，red 或任何异常均返回 false。
     */
    public boolean isAvailable() {
        try {
            HealthStatus status = elasticsearchClient.cluster().health(h -> h.local(true)).status();
            return status == HealthStatus.Green || status == HealthStatus.Yellow;
        } catch (Exception e) {
            warnRateLimited("Elasticsearch 健康检查失败，按不可用处理", e);
            return false;
        }
    }

    /**
     * 按关键词、可选分类与排序检索公开可见的论坛帖子。
     *
     * <p>查询使用官方 Java Client 的类型化 SearchRequest：multi_match 在标题（权重4）、摘要（权重2）、正文上 OR 匹配；
     * 分类/可见性用 term 过滤；pinned 降序且缺失放最后，其余排序最后都以数值字段 id 降序打破并列。
     * 只取最多 10000 条候选 hit 的 {@code _id}（不下载全文 source），回表过滤已删除/下架/不存在后，
     * 以可见集合计算总数并只加载当前页完整数据。禁止部分结果；即使服务端返回 HTTP 200 且
     * {@code timed_out=true} 也视为不可信并回退 MySQL。</p>
     *
     * @return 正常零命中返回空分页；关键词为空、索引缺失、请求异常、分片失败或窗口超限返回 null 回退 MySQL
     */
    public PageResult<PostListVO> search(int page, int size, String category, String keyword, String sort) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) {
            return null;
        }
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        long offset = (long) (safePage - 1) * safeSize;
        if (offset + safeSize > MAX_RESULT_WINDOW) {
            log.debug("ES 搜索分页超出安全窗口，回退数据库查询：page={}, size={}", safePage, safeSize);
            return null;
        }
        try {
            Query query = buildQuery(category, kw);
            List<SortOptions> sorts = buildSort(sort);
            SearchRequest request = SearchRequest.of(r -> r.index(INDEX_NAME)
                    .query(query)
                    .sort(sorts)
                    .from(0)
                    .size(MAX_RESULT_WINDOW)
                    .trackTotalHits(t -> t.enabled(true))
                    // 命中只需 id 回表；绝不能把一万篇全文 _source 拉回 JVM 再丢弃。
                    .source(s -> s.fetch(false))
                    // 分片超时/失败时宁可让官方客户端抛错或显式回退，也不返回截断成“精确”的候选集。
                    .allowPartialSearchResults(false)
                    .timeout(SEARCH_TIMEOUT.toMillis() + "ms"));
            SearchResponse<JsonData> response = elasticsearchClient.search(request, JsonData.class);
            if (response == null) {
                return null;
            }
            if (response.timedOut() || Boolean.TRUE.equals(response.terminatedEarly())) {
                warnRateLimited("Elasticsearch 搜索超时或提前终止，回退数据库查询", null);
                return null;
            }
            ShardStatistics shardStats = response.shards();
            Number failedShards = shardStats == null ? null : shardStats.failed();
            if (failedShards == null) {
                return null;
            }
            if (failedShards.longValue() > 0) {
                warnRateLimited("Elasticsearch 搜索存在分片失败，回退数据库查询", null);
                return null;
            }
            HitsMetadata<JsonData> hits = response.hits();
            TotalHits total = hits == null ? null : hits.total();
            if (total == null) {
                return null;
            }
            long rawTotal = total.value();
            List<Hit<JsonData>> rawHits = hits.hits();
            if (rawHits == null) {
                rawHits = Collections.emptyList();
            }
            if (total.relation() != TotalHitsRelation.Eq
                    || rawTotal > MAX_RESULT_WINDOW || rawHits.size() < rawTotal) {
                log.debug("ES 搜索命中数无法安全验证（total={}, returned={}, relation={}），回退数据库查询",
                        rawTotal, rawHits.size(), total.relation());
                return null;
            }
            List<Long> orderedIds = parseHitIds(rawHits);
            List<Long> visibleIds = filterVisibleIds(orderedIds);
            int fromIndex = (int) Math.min(offset, visibleIds.size());
            int toIndex = (int) Math.min(offset + safeSize, visibleIds.size());
            List<Long> pageIds = fromIndex >= toIndex
                    ? Collections.emptyList() : new ArrayList<>(visibleIds.subList(fromIndex, toIndex));
            List<PostListVO> records = loadLatestRecords(pageIds);
            return new PageResult<>(records, visibleIds.size(), safePage, safeSize);
        } catch (Exception e) {
            warnRateLimited("Elasticsearch 搜索异常，回退数据库查询", e);
            return null;
        }
    }

    private Query buildQuery(String category, String keyword) {
        BoolQuery.Builder bool = new BoolQuery.Builder();
        bool.must(Query.of(q -> q.multiMatch(m -> m.query(keyword)
                .type(TextQueryType.BestFields)
                .operator(Operator.Or)
                .fields("title^4", "summary^2", "content"))));
        List<Query> filters = new ArrayList<>();
        filters.add(Query.of(q -> q.term(t -> t.field("hidden").value(false))));
        filters.add(Query.of(q -> q.term(t -> t.field("deleted").value(0))));
        String normalizedCategory = category == null ? "" : category.trim();
        if (!normalizedCategory.isEmpty() && !ALL_CATEGORY.equals(normalizedCategory)) {
            filters.add(Query.of(q -> q.term(t -> t.field("category").value(normalizedCategory))));
        }
        bool.filter(filters);
        return Query.of(q -> q.bool(bool.build()));
    }

    private List<SortOptions> buildSort(String sort) {
        List<SortOptions> sorts = new ArrayList<>();
        String normalizedSort = sort == null ? "" : sort.trim().toLowerCase();
        if ("latest".equals(normalizedSort)) {
            sorts.add(fieldDesc("createdAt"));
            sorts.add(fieldDesc("id"));
        } else if ("hot".equals(normalizedSort)) {
            sorts.add(fieldDesc("likeCount"));
            sorts.add(fieldDesc("commentCount"));
            sorts.add(fieldDesc("viewCount"));
            sorts.add(fieldDesc("id"));
        } else if ("views".equals(normalizedSort)) {
            sorts.add(fieldDesc("viewCount"));
            sorts.add(fieldDesc("id"));
        } else {
            sorts.add(SortOptions.of(s -> s.score(score -> score.order(SortOrder.Desc))));
            sorts.add(fieldDesc("createdAt"));
            sorts.add(fieldDesc("id"));
        }
        // 显式 missing=_last：ES 字段降序默认把缺失值排最前，会让 pinned 缺省或未设置的文档盖过置顶内容。
        sorts.add(0, SortOptions.of(s -> s.field(f -> f.field("pinned").order(SortOrder.Desc).missing("_last"))));
        return sorts;
    }

    private static SortOptions fieldDesc(String field) {
        return SortOptions.of(s -> s.field(f -> f.field(field).order(SortOrder.Desc)));
    }

    /** 创建或更新单篇帖子文档；存在事务时仅在提交后读取最新数据库并同步，失败不回抛业务。 */
    public void indexPost(Long postId) {
        if (postId == null) {
            return;
        }
        runAfterCommitOrNow(() -> syncPostDocument(postId),
                "同步帖子到 Elasticsearch 失败，postId=" + postId + "（业务不受影响）");
    }

    private void syncPostDocument(Long postId) {
        synchronized (indexMonitor) {
            try {
                Post post = postMapper.selectById(postId);
                if (!isPubliclyVisible(post)) {
                    deleteDocument(postId);
                    return;
                }
                ensureIndex();
                repository.save(toDocument(post), RefreshPolicy.WAIT_UNTIL);
            } catch (Exception e) {
                warnRateLimited("同步帖子到 Elasticsearch 失败，postId=" + postId + "（业务不受影响）", e);
            }
        }
    }

    /** 删除不存在文档或索引视为成功；有事务时等提交后执行。 */
    public void deletePost(Long postId) {
        if (postId == null) {
            return;
        }
        runAfterCommitOrNow(() -> removePostDocument(postId),
                "从 Elasticsearch 删除帖子文档失败，postId=" + postId + "（业务不受影响）");
    }

    private void removePostDocument(Long postId) {
        synchronized (indexMonitor) {
            try {
                deleteDocument(postId);
            } catch (Exception e) {
                warnRateLimited("从 Elasticsearch 删除帖子文档失败，postId=" + postId + "（业务不受影响）", e);
            }
        }
    }

    /** 实际删除文档；没有索引直接成功。仓库仍显式等待刷新，保证删除后立即不可搜到。 */
    private void deleteDocument(Long postId) {
        IndexOperations indexOperations = operations.indexOps(PostSearchDocument.class);
        if (!indexOperations.exists()) {
            return;
        }
        repository.deleteById(String.valueOf(postId), RefreshPolicy.WAIT_UNTIL);
    }

    /**
     * 业务事务中只注册 afterCommit：提交前或回滚时绝不读取/写入索引；提交后的搜索异常在旁路就地吞掉。
     * 无实际事务的调用（如重建）则直接执行。活动事务却无法注册同步时宁可跳过本次更新，也不提前写未提交数据。
     */
    private void runAfterCommitOrNow(Runnable task, String warningMessage) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            runIndexTaskSafely(task, warningMessage);
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            warnRateLimited("当前存在活动事务但事务同步未激活，跳过本次搜索索引更新（后续重建可恢复）："
                    + warningMessage, null);
            return;
        }
        try {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runIndexTaskSafely(task, warningMessage);
                }
            });
        } catch (Exception e) {
            warnRateLimited("注册事务提交后搜索同步失败（本次未更新索引，后续重建可恢复）：" + warningMessage, e);
        }
    }

    private void runIndexTaskSafely(Runnable task, String warningMessage) {
        try {
            task.run();
        } catch (Throwable e) {
            warnRateLimited(warningMessage, e);
        }
    }

    /**
     * 全量重建本服务专属索引：先完整读取公开帖子（读库失败保留旧索引），再在互斥锁内重建索引和映射，
     * 每批最多100篇调用仓库 saveAll 且 WAIT_UNTIL。全部成功返回写入数；任何失败返回0，索引可能部分完成。
     */
    public int reindexAll() {
        synchronized (indexMonitor) {
            try {
                List<Post> visiblePosts = loadAllVisiblePosts();
                ensureIndex();
                clearIndex();
                int written = 0;
                for (int start = 0; start < visiblePosts.size(); start += REINDEX_BATCH_SIZE) {
                    List<Post> batch = visiblePosts.subList(start,
                            Math.min(start + REINDEX_BATCH_SIZE, visiblePosts.size()));
                    List<PostSearchDocument> documents = new ArrayList<>(batch.size());
                    for (Post post : batch) {
                        if (post != null && post.getId() != null) {
                            documents.add(toDocument(post));
                        }
                    }
                    if (documents.isEmpty()) {
                        continue;
                    }
                    try {
                        repository.saveAll(documents, RefreshPolicy.WAIT_UNTIL);
                    } catch (Exception batchError) {
                        log.error("Elasticsearch 全量同步中止：批量写入失败，索引 {} 可能不完整，请重试 reindexAll：{}",
                                INDEX_NAME, batchError.toString());
                        return 0;
                    }
                    written += documents.size();
                }
                log.info("Elasticsearch 全量同步完成：索引 {}，成功写入 {} 篇公开帖子", INDEX_NAME, written);
                return written;
            } catch (Exception e) {
                log.error("Elasticsearch 全量同步失败：索引 {}，返回 0，搜索将回退 MySQL：{}",
                        INDEX_NAME, e.toString(), e);
                return 0;
            }
        }
    }

    /** 应用就绪后再与 ES 同步，ES 暂时不可用只记日志，不阻断应用启动或数据库查询回退。 */
    @EventListener(ApplicationReadyEvent.class)
    public void syncIndexOnStartup() {
        try {
            reindexAll();
        } catch (Exception e) {
            log.warn("启动时自动同步 Elasticsearch 索引失败（不影响后端启动，搜索回退 MySQL）：{}", e.toString());
        }
    }

    /**
     * 校验当前同名索引 mapping 与代码声明是否兼容；不存在则按 @Document/@Field/@Setting 创建，
     * 旧映射不兼容时只删除并重建本服务独占的索引。全部通过 Spring Data 的 IndexOperations 完成。
     */
    private void ensureIndex() {
        IndexOperations indexOperations = operations.indexOps(PostSearchDocument.class);
        for (int attempt = 0; attempt < 3; attempt++) {
            if (indexOperations.exists()) {
                if (isMappingCompatible(indexOperations.getMapping())) {
                    return;
                }
                log.warn("索引 {} 的 mapping 与当前搜索契约不兼容，仅删除并按 Spring Data 元数据重建该专属索引",
                        INDEX_NAME);
                indexOperations.delete();
            }
            if (indexOperations.createWithMapping()) {
                return;
            }
        }
        throw new IllegalStateException("无法创建兼容的 Elasticsearch 索引：" + INDEX_NAME);
    }

    /**
     * 兼容性只看检索能否正确工作的声明字段：类型、三文本字段的分析器、日期三段格式。
     * indexOps.getMapping() 不同版本可能返回带 properties 的包装或直接返回属性表，这里统一解包。
     */
    private boolean isMappingCompatible(Map<String, Object> rawMapping) {
        if (rawMapping == null) {
            return false;
        }
        JsonNode properties = extractMappingProperties(objectMapper.valueToTree(rawMapping));
        if (properties == null || !properties.isObject()) {
            return false;
        }
        for (Map.Entry<String, String> expected : REQUIRED_FIELD_TYPES.entrySet()) {
            JsonNode definition = properties.path(expected.getKey());
            if (!expected.getValue().equals(definition.path("type").asText(""))) {
                return false;
            }
        }
        for (String field : TEXT_FIELDS) {
            JsonNode definition = properties.path(field);
            if (!PostSearchDocument.INDEX_ANALYZER.equals(definition.path("analyzer").asText(""))
                    || !PostSearchDocument.SEARCH_ANALYZER.equals(definition.path("search_analyzer").asText(""))) {
                return false;
            }
        }
        String dateFormat = properties.path("createdAt").path("format").asText("");
        return dateFormat.contains("yyyy-MM-dd HH:mm:ss")
                && dateFormat.contains("strict_date_optional_time")
                && dateFormat.contains("epoch_millis");
    }

    private static JsonNode extractMappingProperties(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode properties = node.get("properties");
        if (properties != null && properties.isObject()) {
            return properties;
        }
        JsonNode mappings = node.get("mappings");
        if (mappings != null && mappings.isObject()) {
            JsonNode extracted = extractMappingProperties(mappings);
            if (extracted != null) {
                return extracted;
            }
        }
        JsonNode doc = node.get("_doc");
        if (doc != null && doc.isObject()) {
            JsonNode extracted = extractMappingProperties(doc);
            if (extracted != null) {
                return extracted;
            }
        }
        // 某些 5.x 版本直接返回属性名到字段定义的 Map，不再包一层 properties。
        return node.has("id") && node.has("title") ? node : null;
    }

    /** 清空的是本服务独占索引：删除后按同一 Spring Data 元数据重建，空数据时也保留可写索引。 */
    private void clearIndex() {
        IndexOperations indexOperations = operations.indexOps(PostSearchDocument.class);
        if (indexOperations.exists() && !indexOperations.delete()) {
            throw new IllegalStateException("无法清空 Elasticsearch 索引：" + INDEX_NAME);
        }
        if (!indexOperations.createWithMapping()) {
            throw new IllegalStateException("无法重建 Elasticsearch 索引：" + INDEX_NAME);
        }
    }

    /** 按 id 分批读取全部公开可见帖子；MyBatis-Plus 自动过滤 deleted=1，这里再检查 hidden。 */
    private List<Post> loadAllVisiblePosts() {
        List<Post> visible = new ArrayList<>();
        long lastId = 0L;
        while (true) {
            LambdaQueryWrapper<Post> query = new LambdaQueryWrapper<Post>()
                    .eq(Post::getHidden, false)
                    .gt(Post::getId, lastId)
                    .orderByAsc(Post::getId)
                    .last("LIMIT " + REINDEX_BATCH_SIZE);
            List<Post> batch = postMapper.selectList(query);
            if (batch == null || batch.isEmpty()) {
                break;
            }
            long maxId = lastId;
            for (Post post : batch) {
                if (post == null || post.getId() == null) {
                    continue;
                }
                maxId = Math.max(maxId, post.getId());
                if (isPubliclyVisible(post)) {
                    visible.add(post);
                }
            }
            if (maxId <= lastId) {
                break;
            }
            lastId = maxId;
            if (batch.size() < REINDEX_BATCH_SIZE) {
                break;
            }
        }
        return visible;
    }

    private List<Long> filterVisibleIds(List<Long> orderedIds) {
        if (orderedIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> visible = new ArrayList<>(orderedIds.size());
        for (int start = 0; start < orderedIds.size(); start += VISIBILITY_CHECK_BATCH_SIZE) {
            List<Long> chunk = orderedIds.subList(start,
                    Math.min(start + VISIBILITY_CHECK_BATCH_SIZE, orderedIds.size()));
            List<Post> rows = postMapper.selectList(new LambdaQueryWrapper<Post>()
                    .select(Post::getId, Post::getHidden)
                    .in(Post::getId, chunk));
            Set<Long> visibleInChunk = new HashSet<>();
            if (rows != null) {
                for (Post row : rows) {
                    if (isPubliclyVisible(row)) {
                        visibleInChunk.add(row.getId());
                    }
                }
            }
            for (Long id : chunk) {
                if (visibleInChunk.contains(id)) {
                    visible.add(id);
                }
            }
        }
        return visible;
    }

    /** 从类型化命中对象提取数值 id，去重且保持排序顺序；非法 _id 直接跳过。 */
    private static List<Long> parseHitIds(List<Hit<JsonData>> hits) {
        if (hits.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> orderedIds = new LinkedHashSet<>();
        for (Hit<JsonData> hit : hits) {
            if (hit == null) {
                continue;
            }
            String idText = hit.id();
            try {
                orderedIds.add(Long.parseLong(idText));
            } catch (Exception ignored) {
                log.debug("忽略非数字的 ES 文档 _id：{}", idText);
            }
        }
        return new ArrayList<>(orderedIds);
    }

    /** 按 ES 顺序用数据库最新帖子/作者组装列表；仅当前页完整回表，已不可见的实体再次跳过。 */
    private List<PostListVO> loadLatestRecords(List<Long> orderedIds) {
        if (orderedIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<Post> posts = postMapper.selectByIds(orderedIds);
        Map<Long, Post> visibleById = new HashMap<>();
        if (posts != null) {
            for (Post post : posts) {
                if (isPubliclyVisible(post)) {
                    visibleById.put(post.getId(), post);
                }
            }
        }
        Set<Long> userIds = new LinkedHashSet<>();
        for (Post post : visibleById.values()) {
            if (post.getUserId() != null) {
                userIds.add(post.getUserId());
            }
        }
        Map<Long, UserVO> authors = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<User> users = userMapper.selectByIds(userIds);
            if (users != null) {
                for (User user : users) {
                    if (user != null && user.getId() != null) {
                        authors.put(user.getId(), UserVO.from(user));
                    }
                }
            }
        }
        List<PostListVO> records = new ArrayList<>(visibleById.size());
        for (Long id : orderedIds) {
            Post post = visibleById.get(id);
            if (post != null) {
                records.add(PostCacheService.toListVO(post, authors.get(post.getUserId())));
            }
        }
        return records;
    }

    /** 只把公开可见的实体写入索引或返回给搜索调用方。 */
    private static boolean isPubliclyVisible(Post post) {
        return post != null && post.getId() != null
                && !Boolean.TRUE.equals(post.getHidden())
                && !Integer.valueOf(1).equals(post.getDeleted());
    }

    /** 将数据库实体映射为官方 Spring Data 文档；所有缺省值/空值规则保持原索引契约。 */
    private static PostSearchDocument toDocument(Post post) {
        PostSearchDocument doc = new PostSearchDocument();
        doc.setDocumentId(String.valueOf(post.getId()));
        doc.setPostId(post.getId());
        doc.setUserId(post.getUserId());
        doc.setTitle(nullToEmpty(post.getTitle()));
        doc.setSummary(nullToEmpty(post.getSummary()));
        doc.setContent(nullToEmpty(post.getContent()));
        doc.setCategory(nullToEmpty(post.getCategory()));
        doc.setPinned(Boolean.TRUE.equals(post.getPinned()));
        doc.setLikeCount(post.getLikeCount() == null ? 0L : post.getLikeCount());
        doc.setCommentCount(post.getCommentCount() == null ? 0L : post.getCommentCount());
        doc.setViewCount(post.getViewCount() == null ? 0L : post.getViewCount());
        doc.setCreatedAt(post.getCreatedAt());
        doc.setHidden(Boolean.FALSE);
        doc.setDeleted(0);
        return doc;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 搜索旁路故障可能高频发生，30秒内最多一条 warn 带堆栈，其余降为 debug，避免刷屏。 */
    private void warnRateLimited(String message, Throwable cause) {
        long now = System.currentTimeMillis();
        long last = lastWarnAtMillis.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAtMillis.compareAndSet(last, now)) {
            if (cause == null) {
                log.warn(message);
            } else {
                log.warn(message, cause);
            }
        } else {
            log.debug(message, cause);
        }
    }
}
