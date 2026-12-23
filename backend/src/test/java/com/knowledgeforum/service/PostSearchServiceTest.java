package com.knowledgeforum.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.MultiMatchQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.json.JsonData;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.search.PostSearchDocument;
import com.knowledgeforum.search.PostSearchRepository;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.RefreshPolicy;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 搜索适配器的离线契约测试：事务提交后才回表、显式等待刷新、失败静默降级、Spring Data 查询形状、
 * 回表可见性与分页。真实 ES 7.14 的 mapping、中文分析与排序由联调脚本验证，不在普通单测中启动外部服务。
 */
class PostSearchServiceTest {

    private PostMapper postMapper;
    private UserMapper userMapper;
    private PostSearchRepository repository;
    private ElasticsearchOperations operations;
    private ElasticsearchClient elasticsearchClient;
    private IndexOperations indexOperations;
    private PostSearchService service;

    @BeforeAll
    static void initMyBatisLambdaCache() {
        if (TableInfoHelper.getTableInfo(Post.class) == null) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Post.class);
        }
    }

    @BeforeEach
    void setUp() {
        postMapper = mock(PostMapper.class);
        userMapper = mock(UserMapper.class);
        repository = mock(PostSearchRepository.class);
        operations = mock(ElasticsearchOperations.class);
        elasticsearchClient = mock(ElasticsearchClient.class);
        indexOperations = mock(IndexOperations.class);
        when(operations.indexOps(PostSearchDocument.class)).thenReturn(indexOperations);
        when(indexOperations.createWithMapping()).thenReturn(true);
        service = new PostSearchService(postMapper, userMapper, new ObjectMapper(),
                repository, operations, elasticsearchClient);
    }

    private static Post post(long id) {
        Post post = new Post();
        post.setId(id);
        post.setUserId(2L);
        post.setTitle("标题-" + id);
        post.setSummary("摘要-" + id);
        post.setContent("正文-" + id);
        post.setCategory("后端开发");
        post.setPinned(false);
        post.setHidden(false);
        post.setDeleted(0);
        post.setLikeCount(3);
        post.setCommentCount(2);
        post.setViewCount(8);
        post.setCreatedAt(LocalDateTime.of(2026, 12, 1, 10, 0).plusMinutes(id));
        return post;
    }

    private static Post visibleRow(long id) {
        Post row = new Post();
        row.setId(id);
        row.setHidden(false);
        return row;
    }

    /** 用官方响应构造器造真实 SearchResponse，元数据/超时/命中的类型契约随依赖升级即可被单测发现。 */
    private static SearchResponse<JsonData> hits(long total, TotalHitsRelation relation,
                                                 int failedShards, boolean timedOut, String... ids) {
        List<Hit<JsonData>> rows = new ArrayList<>();
        for (String id : ids) {
            Hit<JsonData> hit = Hit.of(h -> h.index(PostSearchDocument.INDEX_NAME).id(id));
            rows.add(hit);
        }
        return SearchResponse.of(response -> response
                .took(1L)
                .timedOut(timedOut)
                .shards(shards -> shards.successful(1 - failedShards).failed(failedShards).total(1))
                .hits(hits -> hits
                        .total(t -> t.value(total).relation(relation))
                        .hits(rows)));
    }

    @Test
    void indexPostSavesOfficialDocumentImmediatelyWithWaitForRefresh() {
        when(postMapper.selectById(7L)).thenReturn(post(7L));

        service.indexPost(7L);

        ArgumentCaptor<PostSearchDocument> captor = ArgumentCaptor.forClass(PostSearchDocument.class);
        verify(repository).save(captor.capture(), eq(RefreshPolicy.WAIT_UNTIL));
        PostSearchDocument document = captor.getValue();
        assertEquals("7", document.getDocumentId());
        assertEquals(7L, document.getPostId());
        assertEquals("标题-7", document.getTitle());
        assertEquals(LocalDateTime.of(2026, 12, 1, 10, 7), document.getCreatedAt());
        assertEquals(Boolean.FALSE, document.getHidden());
        assertEquals(0, document.getDeleted());
        verify(indexOperations).createWithMapping();
    }

    @Test
    void transactionCommitsBeforeReadingDatabaseAndUpdatingIndex() {
        when(postMapper.selectById(7L)).thenReturn(post(7L));
        RecordingTransactionManager manager = new RecordingTransactionManager();

        new TransactionTemplate(manager).executeWithoutResult(status -> {
            service.indexPost(7L);
            verify(postMapper, never()).selectById(7L);
            verifyNoInteractions(repository);
        });

        assertEquals(1, manager.commits);
        assertEquals(0, manager.rollbacks);
        verify(postMapper).selectById(7L);
        verify(repository).save(any(PostSearchDocument.class), eq(RefreshPolicy.WAIT_UNTIL));
    }

    @Test
    void rolledBackTransactionNeverReadsOrWritesSearch() {
        RecordingTransactionManager manager = new RecordingTransactionManager();

        new TransactionTemplate(manager).executeWithoutResult(status -> {
            service.indexPost(7L);
            status.setRollbackOnly();
        });

        assertEquals(0, manager.commits);
        assertEquals(1, manager.rollbacks);
        verifyNoInteractions(postMapper, repository, operations);
    }

    @Test
    void searchFailureAfterCommitIsSwallowedAndDoesNotRollbackBusiness() {
        when(postMapper.selectById(7L)).thenReturn(post(7L));
        when(repository.save(any(PostSearchDocument.class), eq(RefreshPolicy.WAIT_UNTIL)))
                .thenThrow(new IllegalStateException("Elasticsearch unavailable"));

        assertDoesNotThrow(() -> service.indexPost(7L));

        verify(repository).save(any(PostSearchDocument.class), eq(RefreshPolicy.WAIT_UNTIL));
    }

    @Test
    void hiddenOrMissingPostRemovesTheDocumentAndUnavailableIndexIsAlreadySatisfied() {
        Post hidden = post(8L);
        hidden.setHidden(true);
        when(postMapper.selectById(8L)).thenReturn(hidden);
        when(postMapper.selectById(9L)).thenReturn(null);
        when(indexOperations.exists()).thenReturn(true, false);

        service.indexPost(8L);
        service.indexPost(9L);

        verify(repository).deleteById("8", RefreshPolicy.WAIT_UNTIL);
        verify(repository, never()).deleteById(eq("9"), any());
        verify(repository, never()).save(any(PostSearchDocument.class), any());
    }

    @Test
    void explicitDeleteDoesNotExistSuccessfullyAndNullIdIsNoOp() {
        when(indexOperations.exists()).thenReturn(true);

        assertDoesNotThrow(() -> service.deletePost(55L));
        assertDoesNotThrow(() -> service.deletePost(null));

        verify(repository).deleteById("55", RefreshPolicy.WAIT_UNTIL);
    }

    @Test
    void searchUsesOfficialTypedRequestWithoutFetchingSourceAndReturnsOnlyCurrentPageInHitOrder() throws Exception {
        SearchResponse<JsonData> result = hits(3, TotalHitsRelation.Eq, 0, false, "3", "1", "2");
        when(elasticsearchClient.search(any(SearchRequest.class), eq(JsonData.class)))
                .thenReturn(result);
        when(postMapper.selectList(any())).thenReturn(List.of(visibleRow(3), visibleRow(1), visibleRow(2)));
        when(postMapper.selectByIds(List.of(1L))).thenReturn(List.of(post(1L)));
        when(userMapper.selectByIds(anyList())).thenReturn(List.of());

        PageResult<PostListVO> page = service.search(2, 1, " 后端开发 ", "  缓 存  ", "views");

        assertNotNull(page);
        assertEquals(3, page.getTotal());
        assertEquals(3, page.getPages());
        assertEquals(1, page.getRecords().size());
        assertEquals(1L, page.getRecords().get(0).getId());
        verify(postMapper).selectByIds(List.of(1L));

        ArgumentCaptor<SearchRequest> requestCaptor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(elasticsearchClient).search(requestCaptor.capture(), eq(JsonData.class));
        SearchRequest request = requestCaptor.getValue();
        assertEquals(List.of(PostSearchDocument.INDEX_NAME), request.index());
        assertEquals(0, request.from());
        assertEquals(10000, request.size());
        assertEquals(Boolean.TRUE, request.trackTotalHits().enabled());
        assertEquals("5000ms", request.timeout());
        assertEquals(Boolean.FALSE, request.allowPartialSearchResults());
        assertTrue(request.source().isFetch());
        assertEquals(Boolean.FALSE, request.source().fetch());

        assertTrue(request.query().isBool());
        BoolQuery bool = request.query().bool();
        assertEquals(1, bool.must().size());
        assertTrue(bool.must().get(0).isMultiMatch());
        MultiMatchQuery match = bool.must().get(0).multiMatch();
        assertEquals("缓 存", match.query());
        assertEquals(TextQueryType.BestFields, match.type());
        assertEquals(Operator.Or, match.operator());
        assertEquals(List.of("title^4", "summary^2", "content"), match.fields());
        assertEquals(3, bool.filter().size());
        assertEquals(List.of("hidden", "deleted", "category"), bool.filter().stream()
                .map(filter -> filter.term().field()).toList());

        List<SortOptions> sorts = request.sort();
        assertEquals(3, sorts.size());
        assertTrue(sorts.get(0).isField());
        assertEquals("pinned", sorts.get(0).field().field());
        assertEquals(SortOrder.Desc, sorts.get(0).field().order());
        assertEquals("_last", sorts.get(0).field().missing().stringValue());
        assertEquals("viewCount", sorts.get(1).field().field());
        assertEquals(SortOrder.Desc, sorts.get(1).field().order());
        assertEquals("id", sorts.get(2).field().field());
        assertEquals(SortOrder.Desc, sorts.get(2).field().order());
    }

    @Test
    void normalZeroHitsReturnsEmptyPageWithoutDatabaseLookup() throws Exception {
        SearchResponse<JsonData> result = hits(0, TotalHitsRelation.Eq, 0, false);
        when(elasticsearchClient.search(any(SearchRequest.class), eq(JsonData.class)))
                .thenReturn(result);

        PageResult<PostListVO> page = service.search(1, 9, null, "没有结果", "latest");

        assertNotNull(page);
        assertEquals(0, page.getTotal());
        assertEquals(0, page.getPages());
        assertTrue(page.getRecords().isEmpty());
        verify(postMapper, never()).selectList(any());
        verify(postMapper, never()).selectByIds(anyList());
    }

    @Test
    void timedOutOrUnknownMetadataAndFailuresFallBackInsteadOfReturningTruncatedResults() throws Exception {
        SearchResponse<JsonData> unknownTotal = hits(10000, TotalHitsRelation.Gte, 0, false, "1");
        SearchResponse<JsonData> serverTimedOut = hits(1, TotalHitsRelation.Eq, 0, true, "1");
        SearchResponse<JsonData> shardFailure = hits(1, TotalHitsRelation.Eq, 1, false, "1");
        when(elasticsearchClient.search(any(SearchRequest.class), eq(JsonData.class)))
                .thenReturn(unknownTotal)
                .thenReturn(serverTimedOut)
                .thenReturn(shardFailure)
                .thenThrow(new IllegalStateException("connection refused"));

        assertNull(service.search(1, 10, null, "未知总数", "latest"));
        assertNull(service.search(1, 10, null, "服务端超时", "latest"));
        assertNull(service.search(1, 10, null, "分片失败", "latest"));
        assertNull(service.search(1, 10, null, "连接失败", "latest"));
        verify(postMapper, never()).selectByIds(anyList());
    }

    @Test
    void invalidPagingInputFallsBackBeforeCallingElasticsearch() throws Exception {
        assertNull(service.search(1, 10, null, "   ", "latest"));
        assertNull(service.search(201, 50, null, "超过窗口", "latest"));
        verify(elasticsearchClient, never()).search(any(SearchRequest.class), eq(JsonData.class));
        verifyNoInteractions(elasticsearchClient);
    }

    @Test
    void malformedAndInvisibleHitIdsAreFilteredBeforePageLoading() throws Exception {
        SearchResponse<JsonData> result = hits(3, TotalHitsRelation.Eq, 0, false, "3", "not-a-number", "1");
        when(elasticsearchClient.search(any(SearchRequest.class), eq(JsonData.class)))
                .thenReturn(result);
        Post takenDown = visibleRow(3);
        takenDown.setHidden(true);
        when(postMapper.selectList(any())).thenReturn(List.of(takenDown, visibleRow(1)));
        when(postMapper.selectByIds(List.of(1L))).thenReturn(List.of(post(1L)));
        when(userMapper.selectByIds(anyList())).thenReturn(List.of());

        PageResult<PostListVO> page = service.search(1, 10, "全部", "命中", "latest");

        assertNotNull(page);
        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
        assertEquals(1L, page.getRecords().get(0).getId());
        assertFalse(page.getRecords().isEmpty());
    }

    /** 真实驱动 Spring 的 TransactionTemplate 生命周期，不通过手工调用 afterCommit 模拟事务。 */
    private static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private int commits;
        private int rollbacks;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            // 测试不需要连接资源，只需要 Activity/Synchronization 状态和真实的提交/回滚回调。
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
        }
    }
}
