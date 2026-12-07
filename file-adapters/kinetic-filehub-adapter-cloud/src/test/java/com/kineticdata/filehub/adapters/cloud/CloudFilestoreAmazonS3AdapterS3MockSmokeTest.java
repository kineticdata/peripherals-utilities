package com.kineticdata.filehub.adapters.cloud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.kineticdata.filehub.adapter.Document;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.io.IOUtils;
import org.junit.Test;

/**
 * Smoke test against a real S3-compatible store (ENG-538): upload, list, download and delete
 * through the adapter and jclouds over HTTP. Skipped unless -Ds3mock.endpoint is set, e.g.
 *
 * <pre>
 * docker run --rm -d -p 9090:9090 -e COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS=smoke adobe/s3mock
 * mvn test -Dtest=CloudFilestoreAmazonS3AdapterS3MockSmokeTest -Ds3mock.endpoint=http://localhost:9090
 * </pre>
 */
public class CloudFilestoreAmazonS3AdapterS3MockSmokeTest {

    private static final String ENDPOINT = System.getProperty("s3mock.endpoint");
    private static final String BUCKET = System.getProperty("s3mock.bucket", "smoke");

    private CloudFilestoreAmazonS3Adapter adapter(String encrypt) {
        Map<String, String> values = new HashMap<>();
        values.put(CloudFilestoreAmazonS3Adapter.Properties.ACCESS_KEY, "AKIDEXAMPLE");
        values.put(CloudFilestoreAmazonS3Adapter.Properties.SECRET_ACCESS_KEY, "secret");
        values.put(CloudFilestoreAmazonS3Adapter.Properties.BUCKET, BUCKET);
        values.put(CloudFilestoreAmazonS3Adapter.Properties.ENCRYPT_FILES, encrypt);
        values.put(CloudFilestoreAmazonS3Adapter.Properties.ROOT_FOLDER, "eng-538");
        CloudFilestoreAmazonS3Adapter adapter = new CloudFilestoreAmazonS3Adapter();
        adapter.initialize(values);
        adapter.endpointOverride = ENDPOINT;
        return adapter;
    }

    @Test
    public void uploadListDownloadDelete() throws Exception {
        roundTrip("No", "plain.txt");
    }

    @Test
    public void uploadListDownloadDelete_encrypted() throws Exception {
        roundTrip("Yes", "encrypted.txt");
    }

    private void roundTrip(String encrypt, String name) throws Exception {
        assumeTrue(ENDPOINT != null && !ENDPOINT.isEmpty()); // set -Ds3mock.endpoint to run
        CloudFilestoreAmazonS3Adapter adapter = adapter(encrypt);
        String content = "ENG-538 smoke " + name;

        adapter.putDocument(name,
            new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), "text/plain");

        assertTrue(name + " not listed", names(adapter.getDocuments("")).contains(name));

        Document document = adapter.getDocument(name);
        assertNotNull(document);
        try (InputStream in = document.openStream()) {
            assertEquals(content, IOUtils.toString(in, "UTF-8"));
        }

        adapter.deleteDocument(name);
        assertFalse(name + " still listed", names(adapter.getDocuments("")).contains(name));
    }

    private static List<String> names(List<? extends Document> documents) {
        List<String> names = new ArrayList<>();
        for (Document d : documents) {
            names.add(d.getName());
        }
        return names;
    }
}
