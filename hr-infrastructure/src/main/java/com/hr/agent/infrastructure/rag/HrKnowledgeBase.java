package com.hr.agent.infrastructure.rag;

import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import com.hr.agent.domain.policy.PolicyDocument;
import com.hr.agent.domain.policy.PolicyDocumentRepository;
import io.agentscope.core.embedding.EmbeddingModel;
import io.agentscope.core.embedding.dashscope.DashScopeTextEmbedding;
import io.agentscope.core.embedding.openai.OpenAITextEmbedding;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.rag.Knowledge;
import io.agentscope.core.rag.knowledge.SimpleKnowledge;
import io.agentscope.core.rag.model.Document;
import io.agentscope.core.rag.model.DocumentMetadata;
import io.agentscope.core.rag.model.RetrieveConfig;
import io.agentscope.core.rag.reader.ReaderInput;
import io.agentscope.core.rag.reader.SplitStrategy;
import io.agentscope.core.rag.reader.TextReader;
import io.agentscope.core.rag.store.InMemoryStore;
import io.agentscope.core.rag.store.QdrantStore;
import io.agentscope.core.rag.store.VDBStoreBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 人事制度 RAG 知识库：AgentScope SimpleKnowledge + Reader + EmbeddingModel + QdrantStore/InMemoryStore。
 * 支持 Agentic RAG（retrieve_knowledge 工具）与 Generic RAG（推理前自动注入）两种模式。
 */
@Service
public class HrKnowledgeBase {

    private static final Logger log = LoggerFactory.getLogger(HrKnowledgeBase.class);

    private final AgentScopeProperties properties;
    private final PolicyDocumentRepository policyRepository;
    private final EmbeddingModel embeddingModel;
    private final VDBStoreBase vectorStore;
    private final SimpleKnowledge knowledge;
    private final String backend;
    private int chunkCount;

    public HrKnowledgeBase(AgentScopeProperties properties, PolicyDocumentRepository policyRepository) {
        this.properties = properties;
        this.policyRepository = policyRepository;
        this.embeddingModel = resolveEmbedding(properties.embedding());
        this.vectorStore = resolveStore(properties.qdrant(), embeddingModel.getDimensions());
        this.knowledge = SimpleKnowledge.builder()
                .embeddingModel(embeddingModel)
                .embeddingStore(vectorStore)
                .build();
        this.backend = vectorStore instanceof QdrantStore ? "Qdrant" : "InMemory";
        log.info("[RAG] backend={}, embedding={}, dimensions={}", backend,
                embeddingModel.getModelName(), embeddingModel.getDimensions());
        seedPolicies();
    }

    public Knowledge knowledge() {
        return knowledge;
    }

    public String backend() {
        return backend;
    }

    public String embeddingModelName() {
        return embeddingModel.getModelName();
    }

    public int chunkCount() {
        return chunkCount;
    }

    public List<Document> retrieve(String query, int limit, double scoreThreshold) {
        return knowledge.retrieve(query, RetrieveConfig.builder()
                .limit(Math.max(1, Math.min(limit, 20)))
                .scoreThreshold(scoreThreshold)
                .build()).block();
    }

    /** 新增/更新制度文档时同步增量索引到向量库。 */
    public int indexPolicy(PolicyDocument policy) {
        List<Document> docs = chunkPolicy(policy);
        if (!docs.isEmpty()) {
            knowledge.addDocuments(docs).block();
            chunkCount += docs.size();
        }
        return docs.size();
    }

    public void reindexAll() {
        if (vectorStore instanceof InMemoryStore memoryStore) {
            memoryStore.clear();
        }
        seedPolicies();
    }

    public Map<String, Object> status() {
        return Map.of(
                "backend", backend,
                "embeddingModel", embeddingModel.getModelName(),
                "dimensions", embeddingModel.getDimensions(),
                "chunkCount", chunkCount,
                "ragModes", "AGENTIC + GENERIC");
    }

    private void seedPolicies() {
        List<PolicyDocument> policies = policyRepository.findAll(true);
        int total = 0;
        for (PolicyDocument p : policies) {
            total += indexPolicy(p);
        }
        this.chunkCount = total;
        log.info("[RAG] 已索引 {} 份制度文档，{} 个分块", policies.size(), total);
    }

    private List<Document> chunkPolicy(PolicyDocument policy) {
        String content = "# " + policy.getTitle() + "\n\n" + policy.getContent();
        TextReader reader = new TextReader(512, SplitStrategy.PARAGRAPH, 50);
        List<Document> chunks = reader.read(ReaderInput.fromString(content)).block();
        List<Document> result = new ArrayList<>();
        if (chunks == null) return result;
        for (int i = 0; i < chunks.size(); i++) {
            Document src = chunks.get(i);
            String text = src.getMetadata().getContentText();
            if (text == null || text.isBlank()) continue;
            DocumentMetadata meta = DocumentMetadata.builder()
                    .content(TextBlock.builder().text(text).build())
                    .docId(policy.getId())
                    .chunkId(policy.getId() + "-c" + i + "-" + UUID.randomUUID().toString().substring(0, 6))
                    .payload(Map.of(
                            "title", policy.getTitle(),
                            "category", policy.getCategory(),
                            "version", policy.getVersion(),
                            "chunkIndex", i))
                    .build();
            Document doc = new Document(meta);
            double[] embedding = embeddingModel.embed(meta.getContent()).block();
            if (embedding != null) doc.setEmbedding(embedding);
            result.add(doc);
        }
        return result;
    }

    private static EmbeddingModel resolveEmbedding(AgentScopeProperties.Embedding cfg) {
        String provider = cfg.provider() == null ? "" : cfg.provider().toLowerCase();
        if ("dashscope".equals(provider) && System.getenv("DASHSCOPE_API_KEY") != null) {
            return DashScopeTextEmbedding.builder()
                    .apiKey(System.getenv("DASHSCOPE_API_KEY"))
                    .modelName(cfg.dashscopeModel())
                    .dimensions(cfg.dimensions())
                    .build();
        }
        if ("openai".equals(provider) && System.getenv("OPENAI_API_KEY") != null) {
            return OpenAITextEmbedding.builder()
                    .apiKey(System.getenv("OPENAI_API_KEY"))
                    .modelName("text-embedding-3-small")
                    .dimensions(cfg.dimensions())
                    .build();
        }
        return new LocalHashEmbeddingModel(cfg.dimensions());
    }

    private static VDBStoreBase resolveStore(AgentScopeProperties.Qdrant cfg, int dimensions) {
        if (cfg.enabled()) {
            try {
                QdrantStore.Builder builder = QdrantStore.builder()
                        .location(cfg.location())
                        .collectionName(cfg.collection())
                        .dimensions(dimensions);
                if (cfg.secret() != null && !cfg.secret().isBlank()) {
                    builder.apiKey(cfg.secret());
                }
                QdrantStore store = builder.build();
                log.info("[RAG] Qdrant 已连接: {} / {}", cfg.location(), cfg.collection());
                return store;
            } catch (Exception ex) {
                log.warn("[RAG] Qdrant 不可用，降级为 InMemoryStore: {}", ex.getMessage());
            }
        }
        return InMemoryStore.builder().dimensions(dimensions).build();
    }
}
