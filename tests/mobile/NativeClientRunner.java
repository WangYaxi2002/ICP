package io.icp.mobile;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** JVM adapter used only by mobile_native.py. All test session data stays in memory. */
public final class NativeClientRunner implements IcpClient.SessionStore {
    private final Map<String, String> cookies = new HashMap<>();

    @Override
    public String read(String origin) {
        return cookies.getOrDefault(origin, "");
    }

    @Override
    public void write(String origin, String value) {
        cookies.put(origin, value);
    }

    private static void reply(int status, String data) {
        System.out.println(
                status
                        + "\t"
                        + Base64.getEncoder()
                                .encodeToString(data.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        NativeClientRunner store = new NativeClientRunner();
        BufferedReader in =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line; (line = in.readLine()) != null; ) {
            String[] fields = line.split("\t", -1);
            for (int i = 0; i < fields.length; i++)
                fields[i] =
                        new String(Base64.getDecoder().decode(fields[i]), StandardCharsets.UTF_8);
            try {
                if (fields[6].equals("normalize")) {
                    reply(200, IcpClient.normalize(fields[0]));
                    continue;
                }
                if (fields[6].equals("forget")) {
                    store.cookies.clear();
                    reply(204, "");
                    continue;
                }
                IcpClient client = new IcpClient(fields[0], store);
                Map<String, String> headers = new HashMap<>();
                if (!fields[4].isEmpty()) headers.put("X-CSRF-TOKEN", fields[4]);
                if (!fields[5].isEmpty()) headers.put("Idempotency-Key", fields[5]);
                ByteArrayOutputStream out =
                        fields[6].equals("export") ? new ByteArrayOutputStream() : null;
                IcpClient.Response response =
                        client.call(fields[1], fields[2], fields[3], headers, out);
                reply(
                        response.status,
                        out != null && response.status == 200
                                ? out.toString("UTF-8")
                                : response.text);
            } catch (IcpClient.Failure f) {
                reply(0, f.code);
            }
        }
    }
}
