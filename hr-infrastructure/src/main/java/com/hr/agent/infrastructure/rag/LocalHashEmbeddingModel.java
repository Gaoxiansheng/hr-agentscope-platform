package com.hr.agent.infrastructure.rag;

import io.agentscope.core.embedding.EmbeddingModel;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 离线确定性向量模型：基于字符 Bigram + 汉字/词元哈希投影，输出 L2 归一化向量。
 * 作用：在无 DASHSCOPE_API_KEY / OPENAI_API_KEY 时，仍可完整跑通 AgentScope RAG + Qdrant 链路；
 * 生产环境通过 hr.embedding.provider=dashscope 切换为真实语义向量模型。
 */
public class LocalHashEmbeddingModel implements EmbeddingModel {

    private final int dimensions;

    public LocalHashEmbeddingModel(int dimensions) {
        this.dimensions = dimensions > 0 ? dimensions : 1024;
    }

    @Override
    public Mono<double[]> embed(ContentBlock content) {
        return Mono.fromSupplier(() -> {
            String text = content instanceof TextBlock tb ? tb.getText()
                    : (content == null ? "" : content.toString());
            double[] vec = new double[dimensions];
            String normalized = text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            for (int i = 0; i < normalized.length(); i++) {
                char c = normalized.charAt(i);
                if (Character.isLetterOrDigit(c)) {
                    add(vec, String.valueOf(c));
                }
                if (i + 1 < normalized.length()) {
                    add(vec, normalized.substring(i, i + 2));
                }
                if (i + 2 < normalized.length() && Character.isIdeographic(c)) {
                    add(vec, normalized.substring(i, i + 3));
                }
            }
            double norm = 0.0;
            for (double v : vec) norm += v * v;
            norm = Math.sqrt(norm);
            if (norm > 0) {
                for (int i = 0; i < vec.length; i++) vec[i] /= norm;
            }
            return vec;
        });
    }

    private void add(double[] vec, String token) {
        int h = fnv1a(token);
        int idx = Math.abs(h) % vec.length;
        vec[idx] += ((h & 1) == 0 ? 1.0 : -1.0);
    }

    private static int fnv1a(String s) {
        int hash = 0x811c9dc5;
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            hash ^= b & 0xff;
            hash *= 0x01000193;
        }
        return hash;
    }

    @Override
    public String getModelName() {
        return "local-hash-embedding-" + dimensions;
    }

    @Override
    public int getDimensions() {
        return dimensions;
    }
}
