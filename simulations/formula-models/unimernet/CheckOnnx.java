/* Run with the same ONNX Runtime JVM jar as the desktop app, after validate_unimernet.py:
 * java --enable-native-access=ALL-UNNAMED -cp <onnxruntime.jar> CheckOnnx.java <export-dir>
 * Verifies both packages using the real Java/native API and a handwritten input fixture.
 */
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

class CheckOnnx {
    static OnnxTensor emptyCache(OrtEnvironment env, OrtSession decoder, String name) throws Exception {
        var shape = ((TensorInfo) decoder.getInputInfo().get(name).getInfo()).getShape().clone();
        for (int i = 0; i < shape.length; i++) if (shape[i] < 0) shape[i] = 0;
        return OnnxTensor.createTensor(env, FloatBuffer.allocate(0), shape);
    }

    static void check(Path directory, String suffix) throws Exception {
        var env = OrtEnvironment.getEnvironment();
        var pixels = ByteBuffer.wrap(Files.readAllBytes(directory.resolve("jvm-fixture.f32")))
                .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        var expected = Files.readString(directory.resolve("jvm-fixture" + suffix + "-ids.txt")).trim();
        var ids = new ArrayList<Long>();
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(4);
            try (var encoder = env.createSession(directory.resolve("unimernet-base-encoder" + suffix + ".onnx").toString(), options);
                 var decoder = env.createSession(directory.resolve("unimernet-base-decoder" + suffix + ".onnx").toString(), options);
                 var image = OnnxTensor.createTensor(env, pixels, new long[]{1, 1, 192, 672});
                 var encoded = encoder.run(Map.of("pixels", image));
                 var emptyKeys = emptyCache(env, decoder, "past_keys");
                 var emptyValues = emptyCache(env, decoder, "past_values")) {
                var memory = (OnnxTensor) encoded.get(0);
                if (!Arrays.equals(memory.getInfo().getShape(), new long[]{1, 126, 1024}))
                    throw new AssertionError("Unexpected encoder output shape");
                var keys = emptyKeys;
                var values = emptyValues;
                OrtSession.Result previous = null;
                long token = 0;
                boolean ended = false;
                try {
                    for (int step = 0; step < 512; step++) {
                        OrtSession.Result next;
                        try (var input = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{token}), new long[]{1, 1})) {
                            next = decoder.run(Map.of("token", input, "memory", memory,
                                    "past_keys", keys, "past_values", values));
                        }
                        if (previous != null) previous.close();
                        previous = next;
                        token = ((long[]) next.get(0).getValue())[0];
                        keys = (OnnxTensor) next.get(1);
                        values = (OnnxTensor) next.get(2);
                        if (keys.getInfo().getShape()[3] != step + 1 || values.getInfo().getShape()[3] != step + 1)
                            throw new AssertionError("Cache did not grow with the prefix");
                        if (token == 2) { ended = true; break; }
                        ids.add(token);
                    }
                } finally {
                    if (previous != null) previous.close();
                }
                if (!ended) throw new AssertionError("Decoder never emitted EOS");
            }
        }
        var actual = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        if (!expected.equals(actual)) throw new AssertionError("JVM tokens differ from Python ONNX Runtime");
        System.out.println((suffix.isEmpty() ? "FP32" : "INT8") + ": JVM matches Python; " + ids.size() + " tokens, EOS and cache growth verified");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected the model export directory");
        check(Path.of(args[0]), "");
        check(Path.of(args[0]), "-int8");
        Files.writeString(Path.of(args[0]).resolve("jvm-validation.json"),
                "{\"fp32\":\"passed\",\"int8\":\"passed\",\"fixture\":\"expr2-stem4.png\","
                + "\"checks\":[\"tokens match Python\",\"EOS\",\"cache growth\",\"memory shape\"]}\n");
    }
}
