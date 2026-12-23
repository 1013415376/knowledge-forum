package com.knowledgeforum.search;

import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

/**
 * 帖子搜索文档的 Spring Data Elasticsearch 仓库。
 *
 * <p>只负责标准写删：单条保存/删除和全量重建时的 saveAll 都显式传入 {@code RefreshPolicy.WAIT_UNTIL}，
 * 让方法返回后新文档立即可被搜索，而不是依赖仓库默认刷新策略。检索与排序不使用仓库的派生查询，
 * 由 {@code PostSearchService} 通过官方类型化 {@code ElasticsearchClient} 发送 {@code SearchRequest}。</p>
 */
public interface PostSearchRepository extends ElasticsearchRepository<PostSearchDocument, String> {
}
