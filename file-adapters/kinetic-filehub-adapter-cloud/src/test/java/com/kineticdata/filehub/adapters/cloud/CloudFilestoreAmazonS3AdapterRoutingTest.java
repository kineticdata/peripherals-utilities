package com.kineticdata.filehub.adapters.cloud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.inject.Module;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/**
 * Endpoint and region routing through jclouds 2.5.0 (ENG-538). Each test runs the adapter's
 * get / put / list / delete against a recording transport and checks the host and SigV4 region of
 * every request. Nothing is sent over the network.
 */
public class CloudFilestoreAmazonS3AdapterRoutingTest {

    private static final String BUCKET = "kinetic-attachments-example";

    private RecordingHttpModule recorder;

    private CloudFilestoreAmazonS3Adapter adapter(String region, String fips, String encrypt,
            String bucketLocation) {
        Map<String, String> values = new HashMap<>();
        values.put(CloudFilestoreAmazonS3Adapter.Properties.ACCESS_KEY, "AKIDEXAMPLE");
        values.put(CloudFilestoreAmazonS3Adapter.Properties.SECRET_ACCESS_KEY, "secret");
        values.put(CloudFilestoreAmazonS3Adapter.Properties.BUCKET, BUCKET);
        values.put(CloudFilestoreAmazonS3Adapter.Properties.ENCRYPT_FILES, encrypt);
        values.put(CloudFilestoreAmazonS3Adapter.Properties.ROOT_FOLDER, "space");
        if (region != null) {
            values.put(CloudFilestoreAmazonS3Adapter.Properties.REGION, region);
        }
        if (fips != null) {
            values.put(CloudFilestoreAmazonS3Adapter.Properties.FIPS_ENDPOINT, fips);
        }
        CloudFilestoreAmazonS3Adapter adapter = new CloudFilestoreAmazonS3Adapter();
        adapter.initialize(values);
        recorder = new RecordingHttpModule(bucketLocation);
        adapter.contextModules = Collections.<Module>singleton(recorder);
        return adapter;
    }

    private void exercise(CloudFilestoreAmazonS3Adapter adapter) throws Exception {
        adapter.getDocument("attachment.txt");
        adapter.putDocument("attachment.txt",
            new ByteArrayInputStream("hi".getBytes(StandardCharsets.UTF_8)), "text/plain");
        adapter.getDocuments("");
        adapter.deleteDocument("attachment.txt");
    }

    /** Hosts of every request other than GetBucketLocation. */
    private Set<String> objectHosts() {
        Set<String> hosts = new LinkedHashSet<>();
        for (RecordingHttpModule.Recorded r : recorder.requests) {
            if (!isLocationLookup(r)) {
                hosts.add(r.endpoint.getHost());
            }
        }
        return hosts;
    }

    private Set<String> signingRegions() {
        Set<String> regions = new LinkedHashSet<>();
        for (RecordingHttpModule.Recorded r : recorder.requests) {
            if (!isLocationLookup(r)) {
                regions.add(r.signingRegion);
            }
        }
        return regions;
    }

    private boolean sentLocationLookup() {
        for (RecordingHttpModule.Recorded r : recorder.requests) {
            if (isLocationLookup(r)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLocationLookup(RecordingHttpModule.Recorded r) {
        return r.endpoint.getRawQuery() != null && r.endpoint.getRawQuery().contains("location");
    }

    private static Set<String> set(String... values) {
        return new LinkedHashSet<>(java.util.Arrays.asList(values));
    }

    private void assertAllOperationsRan() {
        Set<String> methods = new LinkedHashSet<>();
        for (RecordingHttpModule.Recorded r : recorder.requests) {
            methods.add(r.method);
        }
        assertTrue(recorder.requests.toString(), methods.containsAll(set("GET", "PUT", "DELETE")));
    }

    /*----------------------------------------------------------------------------------------------
     * STANDARD REGIONS: same requests as 1.0.3
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void usEast1_routesLike103() throws Exception {
        exercise(adapter("us-east-1", null, "No", ""));
        assertAllOperationsRan();
        assertTrue(sentLocationLookup());
        // 1.0.5 sent all of these to kinetic-attachments-example.s3-us-east-1.amazonaws.com (NXDOMAIN)
        assertEquals(set(BUCKET + ".s3.amazonaws.com"), objectHosts());
        assertEquals(set("us-east-1"), signingRegions());
    }

    @Test
    public void usEast2_routesLike103() throws Exception {
        exercise(adapter("us-east-2", "No", "No", "us-east-2"));
        assertAllOperationsRan();
        assertTrue(sentLocationLookup());
        assertEquals(set(BUCKET + ".s3-us-east-2.amazonaws.com"), objectHosts());
        assertEquals(set("us-east-2"), signingRegions());
    }

    @Test
    public void noRegion_discoversBucketRegion() throws Exception {
        exercise(adapter(null, null, "No", "eu-west-1"));
        assertAllOperationsRan();
        assertTrue(sentLocationLookup());
        assertEquals(set(BUCKET + ".s3-eu-west-1.amazonaws.com"), objectHosts());
        assertEquals(set("eu-west-1"), signingRegions());
    }

    @Test
    public void usEast1_encryptedUpload_routesLike103() throws Exception {
        exercise(adapter("us-east-1", null, "Yes", ""));
        assertAllOperationsRan();
        assertEquals(set(BUCKET + ".s3.amazonaws.com"), objectHosts());
    }

    /*----------------------------------------------------------------------------------------------
     * GOVCLOUD AND FIPS: pinned, no bucket-location lookup against commercial S3
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void govCloud_isPinned() throws Exception {
        exercise(adapter("us-gov-west-1", "No", "No", "unused"));
        assertAllOperationsRan();
        assertFalse(sentLocationLookup());
        assertEquals(set(BUCKET + ".s3.us-gov-west-1.amazonaws.com"), objectHosts());
        assertEquals(set("us-gov-west-1"), signingRegions());
    }

    @Test
    public void fips_govCloud_usesFipsHostForEveryRequest() throws Exception {
        exercise(adapter("us-gov-west-1", "Yes", "Yes", "unused"));
        assertAllOperationsRan();
        assertFalse(sentLocationLookup());
        assertEquals(set(BUCKET + ".s3-fips.us-gov-west-1.amazonaws.com"), objectHosts());
        assertEquals(set("us-gov-west-1"), signingRegions());
    }

    @Test
    public void fips_govEast_usesFipsHostForEveryRequest() throws Exception {
        exercise(adapter("us-gov-east-1", "Yes", "No", "unused"));
        assertAllOperationsRan();
        assertFalse(sentLocationLookup());
        assertEquals(set(BUCKET + ".s3-fips.us-gov-east-1.amazonaws.com"), objectHosts());
        assertEquals(set("us-gov-east-1"), signingRegions());
    }

    @Test
    public void fips_usEast1_usesFipsHostForEveryRequest() throws Exception {
        // KP-9574 on 7.0 sends these to the non-FIPS s3.amazonaws.com (7.0.1 follow-up)
        exercise(adapter("us-east-1", "Yes", "No", ""));
        assertAllOperationsRan();
        assertFalse(sentLocationLookup());
        assertEquals(set(BUCKET + ".s3-fips.us-east-1.amazonaws.com"), objectHosts());
        assertEquals(set("us-east-1"), signingRegions());
    }

    /*----------------------------------------------------------------------------------------------
     * MISCONFIGURATION: fails before any request is sent
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void legacyFipsPseudoRegion_failsEveryOperationWithoutSendingRequests() throws Exception {
        CloudFilestoreAmazonS3Adapter adapter = adapter("fips-us-gov-west-1", null, "No", "unused");
        try {
            adapter.getDocument("attachment.txt");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("FIPS Endpoint to \"Yes\""));
        }
        try {
            adapter.putDocument("attachment.txt",
                new ByteArrayInputStream("hi".getBytes(StandardCharsets.UTF_8)), "text/plain");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("FIPS Endpoint to \"Yes\""));
        }
        assertTrue(recorder.requests.isEmpty());
    }

    /*----------------------------------------------------------------------------------------------
     * CUSTOM ENDPOINT (test hook)
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void customEndpoint_sendsEverythingToItPathStyle() throws Exception {
        CloudFilestoreAmazonS3Adapter adapter = adapter(null, null, "No", "unused");
        adapter.endpointOverride = "http://localhost:9090";
        exercise(adapter);
        assertAllOperationsRan();
        assertFalse(sentLocationLookup());
        assertEquals(set("localhost"), objectHosts());
        for (RecordingHttpModule.Recorded r : recorder.requests) {
            assertEquals(9090, r.endpoint.getPort());
            assertTrue(r.toString(), r.endpoint.getPath().startsWith("/" + BUCKET));
        }
    }
}
