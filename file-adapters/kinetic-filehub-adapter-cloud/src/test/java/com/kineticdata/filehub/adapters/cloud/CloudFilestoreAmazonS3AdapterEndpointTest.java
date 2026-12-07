package com.kineticdata.filehub.adapters.cloud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Properties;
import org.junit.Test;

/**
 * Endpoint and region resolution (ENG-538): the jclouds overrides built for each Region /
 * FIPS Endpoint combination.
 */
public class CloudFilestoreAmazonS3AdapterEndpointTest {

    private static Properties overrides(String region, boolean fips) {
        return CloudFilestoreAmazonS3Adapter.buildOverrides(region, fips, null);
    }

    private static void assertDiscovered(Properties o, String endpoint) {
        assertEquals(endpoint, o.getProperty("aws-s3.endpoint"));
        assertNull("region must not be pinned", o.getProperty("jclouds.regions"));
        assertEquals(1, o.size());
    }

    private static void assertPinned(Properties o, String region, String endpoint) {
        assertEquals(endpoint, o.getProperty("aws-s3.endpoint"));
        assertEquals(region, o.getProperty("jclouds.regions"));
        assertEquals(endpoint, o.getProperty("jclouds.region." + region + ".endpoint"));
        assertEquals(3, o.size());
    }

    /*----------------------------------------------------------------------------------------------
     * NO REGION
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void noRegion_setsNoOverrides() {
        assertTrue(overrides(null, false).isEmpty());
        assertTrue(overrides("", false).isEmpty());
        assertTrue(overrides("   ", false).isEmpty());
    }

    @Test
    public void noRegion_withFips_isRejected() {
        try {
            overrides("", true);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Region is blank"));
        }
    }

    /*----------------------------------------------------------------------------------------------
     * STANDARD REGIONS (jclouds keeps discovering the bucket region, as in 1.0.3)
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void usEast1_usesDotStyleEndpointAndKeepsDiscovery() {
        // 1.0.5 pinned https://s3-us-east-1.amazonaws.com, a host that doesn't exist
        assertDiscovered(overrides("us-east-1", false), "https://s3.us-east-1.amazonaws.com");
    }

    @Test
    public void otherStandardRegions_useDotStyleEndpointAndKeepDiscovery() {
        assertDiscovered(overrides("us-east-2", false), "https://s3.us-east-2.amazonaws.com");
        assertDiscovered(overrides("us-west-2", false), "https://s3.us-west-2.amazonaws.com");
        assertDiscovered(overrides("eu-west-1", false), "https://s3.eu-west-1.amazonaws.com");
        assertDiscovered(overrides("ap-southeast-2", false), "https://s3.ap-southeast-2.amazonaws.com");
    }

    @Test
    public void region_isTrimmedAndLowerCased() {
        assertDiscovered(overrides("  US-West-2 ", false), "https://s3.us-west-2.amazonaws.com");
    }

    @Test
    public void knownRegions_comeFromJclouds() {
        assertTrue(CloudFilestoreAmazonS3Adapter.JCLOUDS_KNOWN_REGIONS.contains("us-east-1"));
        assertTrue(CloudFilestoreAmazonS3Adapter.JCLOUDS_KNOWN_REGIONS.contains("us-west-2"));
        assertTrue(CloudFilestoreAmazonS3Adapter.JCLOUDS_KNOWN_REGIONS.contains("eu-west-1"));
        assertFalse(CloudFilestoreAmazonS3Adapter.JCLOUDS_KNOWN_REGIONS.contains("us-gov-west-1"));
    }

    /*----------------------------------------------------------------------------------------------
     * REGIONS JCLOUDS DOESN'T KNOW (pinned)
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void govCloud_isPinnedToDotStyleEndpoint() {
        assertPinned(overrides("us-gov-west-1", false), "us-gov-west-1",
            "https://s3.us-gov-west-1.amazonaws.com");
        assertPinned(overrides("us-gov-east-1", false), "us-gov-east-1",
            "https://s3.us-gov-east-1.amazonaws.com");
    }

    @Test
    public void regionNewerThanJclouds_isPinned() {
        assertPinned(overrides("af-south-1", false), "af-south-1", "https://s3.af-south-1.amazonaws.com");
    }

    /*----------------------------------------------------------------------------------------------
     * FIPS (always pinned, so every request goes to the FIPS host)
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void fips_govCloud_isPinnedToFipsEndpoint() {
        assertPinned(overrides("us-gov-west-1", true), "us-gov-west-1",
            "https://s3-fips.us-gov-west-1.amazonaws.com");
        assertPinned(overrides("us-gov-east-1", true), "us-gov-east-1",
            "https://s3-fips.us-gov-east-1.amazonaws.com");
    }

    @Test
    public void fips_commercialRegion_isPinnedToFipsEndpoint() {
        assertPinned(overrides("us-east-1", true), "us-east-1", "https://s3-fips.us-east-1.amazonaws.com");
        assertPinned(overrides("us-west-2", true), "us-west-2", "https://s3-fips.us-west-2.amazonaws.com");
    }

    @Test
    public void legacyFipsPseudoRegion_isRejectedWithReconfigurationHint() {
        for (String legacy : new String[] {"fips-us-gov-west-1", "us-gov-west-1-fips", " FIPS-us-gov-west-1 "}) {
            try {
                overrides(legacy, false);
                fail("expected IllegalArgumentException for " + legacy);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains(
                    "set Region to \"us-gov-west-1\" and FIPS Endpoint to \"Yes\""));
            }
        }
    }

    /*----------------------------------------------------------------------------------------------
     * CUSTOM ENDPOINT (test hook only)
     *--------------------------------------------------------------------------------------------*/

    @Test
    public void customEndpoint_pinsEverythingToItPathStyle() {
        Properties o = CloudFilestoreAmazonS3Adapter.buildOverrides("", false, "http://localhost:9090");
        assertEquals("http://localhost:9090", o.getProperty("aws-s3.endpoint"));
        assertEquals("us-east-1", o.getProperty("jclouds.regions"));
        assertEquals("http://localhost:9090", o.getProperty("jclouds.region.us-east-1.endpoint"));
        assertEquals("false", o.getProperty("jclouds.s3.virtual-host-buckets"));

        o = CloudFilestoreAmazonS3Adapter.buildOverrides("eu-west-1", true, "http://localhost:9090");
        assertEquals("eu-west-1", o.getProperty("jclouds.regions"));
        assertEquals("http://localhost:9090", o.getProperty("jclouds.region.eu-west-1.endpoint"));
    }
}
