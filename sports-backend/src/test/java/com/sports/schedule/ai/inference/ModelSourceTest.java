package com.sports.schedule.ai.inference;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型来源解析测试。
 *
 * <p>当前交付形态：ONNX 模型不随 jar 打包（仓库只保留代码与外部模型目录
 * {@code release/external-models/models}），AI 档在模型缺失时优雅置灰并回退规则编排；
 * 需要启用 AI 时把模型目录指向外部路径即可热替换，无需重新构建 jar。
 *
 * <p>因此这里钉死三件事：① jar 内模型缺失时安全返回空、describe 标注「缺失」；
 * ② 外部目录存在时可读到合法 ONNX（protobuf）内容；③ classpath / file: / 裸路径
 * 的写法容错与等价性。
 */
class ModelSourceTest {

    /** 发布包随附的外部模型目录（ AI 档启用时指向此处）。 */
    private static final Path EXTERNAL_MODELS = Path.of("..", "release", "external-models", "models");

    /** ONNX 是 protobuf 序列化：首个字段为 ir_version(varint)，tag 字节固定 0x08。 */
    private static boolean looksLikeOnnx(byte[] bytes) {
        return bytes != null && bytes.length > 8 && bytes[0] == 0x08;
    }

    private static String externalDir() {
        return EXTERNAL_MODELS.toAbsolutePath().normalize().toString();
    }

    @Test
    @DisplayName("jar 内未打包 ONNX：安全返回空，AI 置灰而非抛异常")
    void classpathModelsAreNotBundled() {
        assertTrue(ModelSource.read("classpath:/models", "algorithm_selector.onnx").isEmpty(),
                "ONNX 不随 jar 交付，classpath 中应无模型");
        assertTrue(ModelSource.read("classpath:/models", "conflict_gnn.onnx").isEmpty());
        assertTrue(ModelSource.read("classpath:/models", "scheme_generator.onnx").isEmpty());
    }

    @Test
    @DisplayName("外部模型目录：可读到合法 ONNX（protobuf）内容")
    void readsFromExternalModelDir() throws IOException {
        Assumptions.assumeTrue(Files.isDirectory(EXTERNAL_MODELS), "外部模型目录不存在，跳过");
        Optional<byte[]> selector = ModelSource.read(externalDir(), "algorithm_selector.onnx");
        assertTrue(selector.isPresent(), "algorithm_selector.onnx 应可从外部模型目录读取");
        assertTrue(looksLikeOnnx(selector.get()), "读到的应是合法 ONNX（protobuf）内容");
        assertTrue(selector.get().length > 1000, "模型体量不应小到可疑");

        assertTrue(ModelSource.read(externalDir(), "conflict_gnn.onnx").isPresent());
        assertTrue(ModelSource.read(externalDir(), "scheme_generator.onnx").isPresent());
        assertTrue(ModelSource.read(externalDir(), "scheme_discriminator.onnx").isPresent());
        assertTrue(ModelSource.read(externalDir(), "scheme_refiner.onnx").isPresent());
        assertTrue(ModelSource.read(externalDir(), "forecast_mimo.onnx").isPresent());
    }

    @Test
    @DisplayName("路径写法容错：classpath / file: / 尾随斜杠均等价")
    void prefixTolerance() {
        assertEquals(ModelSource.read("classpath:/models", "algorithm_selector.onnx").isPresent(),
                ModelSource.read("classpath:/models/", "algorithm_selector.onnx").isPresent());
        assertEquals(ModelSource.read("classpath:/models", "algorithm_selector.onnx").isPresent(),
                ModelSource.read("classpath:models", "algorithm_selector.onnx").isPresent());

        String dir = externalDir();
        assertEquals(ModelSource.read(dir, "algorithm_selector.onnx").isPresent(),
                ModelSource.read(dir + "/", "algorithm_selector.onnx").isPresent());
        assertEquals(ModelSource.read(dir, "algorithm_selector.onnx").isPresent(),
                ModelSource.read("file:" + dir, "algorithm_selector.onnx").isPresent());
    }

    @Test
    @DisplayName("模型缺失：返回空而非异常（调用方据此优雅回退规则编排）")
    void missingReturnsEmpty() {
        assertTrue(ModelSource.read("classpath:/models", "not_exist.onnx").isEmpty());
        assertTrue(ModelSource.read("classpath:/no-such-dir", "algorithm_selector.onnx").isEmpty());
        assertTrue(ModelSource.read("/definitely/not/a/dir", "x.onnx").isEmpty());
        assertTrue(ModelSource.read("classpath:/models", null).isEmpty());
        assertTrue(ModelSource.read("classpath:/models", "  ").isEmpty());
        assertFalse(ModelSource.exists("classpath:/models", "not_exist.onnx"));
    }

    @Test
    @DisplayName("describe：标明 jar 内 / 外部文件来源，并准确标注缺失")
    void describeShowsSourceAndPresence() {
        String inJar = ModelSource.describe("classpath:/models", "algorithm_selector.onnx");
        assertTrue(inJar.contains("jar 内"), "应标明来自 jar 内：" + inJar);
        assertTrue(inJar.contains("缺失"), "未打包进 jar 的模型应标注缺失：" + inJar);

        String missing = ModelSource.describe("classpath:/models", "not_exist.onnx");
        assertTrue(missing.contains("缺失"), "缺失模型应标注：" + missing);

        String external = ModelSource.describe("./ai-models", "algorithm_selector.onnx");
        assertTrue(external.contains("外部文件"), "外部目录应标明来源：" + external);
        assertTrue(external.contains("缺失"));

        if (Files.isRegularFile(EXTERNAL_MODELS.resolve("algorithm_selector.onnx"))) {
            String present = ModelSource.describe(externalDir(), "algorithm_selector.onnx");
            assertTrue(present.contains("外部文件"), present);
            assertFalse(present.contains("缺失"), present);
        }
    }

    @Test
    @DisplayName("file: 前缀与普通路径等价（外部热替换模型）")
    void filePrefixEqualsPlainPath() {
        assertEquals(ModelSource.read("file:/no/such/dir", "x.onnx").isPresent(),
                ModelSource.read("/no/such/dir", "x.onnx").isPresent());
        assertTrue(ModelSource.read("file:/no/such/dir", "x.onnx").isEmpty());
    }
}
