package com.kineticdata.filehub.adapters.cloud;

import com.google.inject.Module;
import com.kineticdata.commons.v1.config.ConfigurableProperty;
import com.kineticdata.commons.v1.config.ConfigurablePropertyMap;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.io.IOUtils;
import org.jclouds.ContextBuilder;
import org.jclouds.aws.s3.AWSS3Client;
import org.jclouds.aws.s3.AWSS3ProviderMetadata;
import org.jclouds.aws.s3.blobstore.options.AWSS3PutObjectOptions;
import org.jclouds.blobstore.BlobStoreContext;
import org.jclouds.http.HttpRequest;
import org.jclouds.io.MutableContentMetadata;
import org.jclouds.io.payloads.BaseMutableContentMetadata;
import org.jclouds.s3.domain.ObjectMetadata;
import org.jclouds.s3.domain.S3Object;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CloudFilestoreAmazonS3Adapter extends CloudFilestoreAdapter {
    
    /** Static class logger. */
    private static final Logger LOGGER = LoggerFactory.getLogger(CloudFilestoreAmazonS3Adapter.class);

    /** Defines the adapter display name. */
    public static final String NAME = "Amazon s3";

    /**
     * Regions that jclouds' aws-s3 provider has built-in endpoints for, read from jclouds itself.
     * For these regions jclouds can look up a bucket's region and route to it, so the adapter
     * leaves jclouds' region map alone (the 1.0.3 behaviour). Any other region (GovCloud, regions
     * newer than the jclouds release) is pinned to an explicit endpoint.
     */
    static final Set<String> JCLOUDS_KNOWN_REGIONS = jcloudsKnownRegions();
    
    /** Defines the collection of property names for the adapter. */
    public static class Properties {
        public static final String ENCRYPT_FILES = "Encrypt Files";
        public static final String ACCESS_KEY = "Access Key";
        public static final String BUCKET = "Bucket";
        public static final String SECRET_ACCESS_KEY = "Secret Access Key";
        public static final String REGION = "Region";
        public static final String ROOT_FOLDER = "Root Folder";
        public static final String FIPS_ENDPOINT = "FIPS Endpoint";
    }
    
    /** 
     * Specifies the configurable properties for the adapter.  These are populated as part of object
     * construction so that the collection of properties (default values, menu options, etc) are 
     * available before the adapter is configured.  These initial properties can be used to 
     * dynamically generate the list of configurable properties, such as when the Kinetic Filehub
     * application prepares the new Filestore display.
     */
    private final ConfigurablePropertyMap properties = new ConfigurablePropertyMap(
        new ConfigurableProperty(Properties.ENCRYPT_FILES).setIsRequired(true)
            .setDescription("Add AES256 Server Side Encryption to files on upload")
            .addPossibleValues("Yes","No"),
        new ConfigurableProperty(Properties.ACCESS_KEY)
            .setIsRequired(true),
        new ConfigurableProperty(Properties.SECRET_ACCESS_KEY)
            .setIsRequired(true)
            .setIsSensitive(true),
        new ConfigurableProperty(Properties.BUCKET)
            .setIsRequired(true),
        new ConfigurableProperty(Properties.REGION)
            .setIsRequired(false),
        new ConfigurableProperty(Properties.ROOT_FOLDER)
            .setIsRequired(false),
        new ConfigurableProperty(Properties.FIPS_ENDPOINT)
            .setIsRequired(false)
            .setDescription("Use a FIPS 140-2 compliant S3 endpoint. Requires Region to be set "
                + "and the region to support FIPS (e.g. us-gov-west-1, us-gov-east-1, us-east-1, "
                + "us-east-2, us-west-1, us-west-2, ca-central-1).")
            .addPossibleValues("Yes","No")
    );

    /**
     * Test hook, not a configurable property: when set, every request is sent to this endpoint
     * (path-style), e.g. a local S3-compatible store in the smoke test.
     */
    String endpointOverride;

    /** Test hook: extra jclouds modules, e.g. one that records requests instead of sending them. */
    Iterable<Module> contextModules = Collections.<Module>emptySet();
    
    
    /*----------------------------------------------------------------------------------------------
     * CONFIGURATION
     *--------------------------------------------------------------------------------------------*/
    
    /**
     * Initializes the filestore adapter.  This method will be called when the properties are first
     * specified, and when the properties are updated.
     * 
     * @param propertyValues 
     */
    @Override
    public void initialize(Map<String, String> propertyValues) {
        // Set the configurable properties
        properties.setValues(propertyValues);
        // Report an unusable Region / FIPS Endpoint combination as soon as it is configured; every
        // filestore operation also fails with the same message until it is corrected.
        try {
            buildOverrides();
        } catch (IllegalArgumentException e) {
            LOGGER.error("Amazon s3 filestore for bucket \"" + getContainer() + "\" is misconfigured: "
                + e.getMessage());
        }
    }

    /**
     * Returns the display name for the adapter.
     * 
     * @return 
     */
    @Override
    public String getName() {
        return NAME;
    }

    /**
     * Returns the collection of configurable properties for the adapter.
     * 
     * @return 
     */
    @Override
    public ConfigurablePropertyMap getProperties() {
        return properties;
    }
    
    
    /*----------------------------------------------------------------------------------------------
     * IMPLEMENTATION METHODS
     *--------------------------------------------------------------------------------------------*/

    @Override
    protected BlobStoreContext buildBlobStoreContext() {
        java.util.Properties overrides;
        try {
            overrides = buildOverrides();
        } catch (IllegalArgumentException e) {
            LOGGER.error("Amazon s3 filestore for bucket \"" + getContainer() + "\" is misconfigured: "
                + e.getMessage());
            throw e;
        }

        return ContextBuilder.newBuilder("aws-s3")
            .credentials(
                properties.getValue(Properties.ACCESS_KEY),
                properties.getValue(Properties.SECRET_ACCESS_KEY))
            .overrides(overrides)
            .modules(contextModules)
            .buildView(BlobStoreContext.class);
    }

    java.util.Properties buildOverrides() {
        return buildOverrides(
            properties.getValue(Properties.REGION),
            "Yes".equals(properties.getValue(Properties.FIPS_ENDPOINT)),
            endpointOverride);
    }

    /**
     * Builds the jclouds overrides for the configured region.
     *
     * <ul>
     *   <li>No region: no overrides; jclouds discovers the bucket's region.</li>
     *   <li>A region jclouds knows, FIPS off: only the provider endpoint is set (dot-style). jclouds
     *       still discovers the bucket's region and routes to its built-in endpoint for it, so the
     *       requests are the same as 1.0.3's.</li>
     *   <li>FIPS on, GovCloud, or a region jclouds doesn't know: the region is pinned, so every
     *       request goes to {@code https://s3[-fips].<region>.amazonaws.com} and no bucket-location
     *       lookup is sent to the commercial {@code s3.amazonaws.com} endpoint.</li>
     * </ul>
     *
     * Dot-style endpoints exist for every standard AWS region and GovCloud; the legacy dash-style
     * {@code s3-<region>} hosts don't (there is no {@code s3-us-east-1.amazonaws.com}). China
     * regions (amazonaws.com.cn) are not supported.
     *
     * @throws IllegalArgumentException if the Region / FIPS Endpoint combination can't work
     */
    static java.util.Properties buildOverrides(String regionValue, boolean fips, String endpointOverride) {
        java.util.Properties overrides = new java.util.Properties();
        String region = regionValue == null ? "" : regionValue.trim().toLowerCase(Locale.ROOT);

        if (region.contains("fips")) {
            String suggested = region.replace("fips-", "").replace("-fips", "");
            throw new IllegalArgumentException("Region \"" + regionValue.trim() + "\" is not an AWS "
                + "region. FIPS pseudo-regions are not supported since kinetic-filehub-adapter-cloud "
                + "1.0.6: set Region to \"" + suggested + "\" and FIPS Endpoint to \"Yes\".");
        }

        if (endpointOverride != null && !endpointOverride.isEmpty()) {
            String pinnedRegion = region.isEmpty() ? "us-east-1" : region;
            overrides.setProperty("aws-s3.endpoint", endpointOverride);
            overrides.setProperty("jclouds.regions", pinnedRegion);
            overrides.setProperty("jclouds.region." + pinnedRegion + ".endpoint", endpointOverride);
            overrides.setProperty("jclouds.s3.virtual-host-buckets", "false");
            return overrides;
        }

        if (region.isEmpty()) {
            if (fips) {
                throw new IllegalArgumentException("FIPS Endpoint is \"Yes\" but Region is blank: "
                    + "set Region to the bucket's region (e.g. us-gov-west-1).");
            }
            return overrides;
        }

        String endpoint = "https://" + (fips ? "s3-fips." : "s3.") + region + ".amazonaws.com";
        overrides.setProperty("aws-s3.endpoint", endpoint);
        if (fips || !JCLOUDS_KNOWN_REGIONS.contains(region)) {
            overrides.setProperty("jclouds.regions", region);
            overrides.setProperty("jclouds.region." + region + ".endpoint", endpoint);
        }
        return overrides;
    }

    private static Set<String> jcloudsKnownRegions() {
        Set<String> regions = new HashSet<>();
        String configured = AWSS3ProviderMetadata.defaultProperties().getProperty("jclouds.regions", "");
        for (String region : configured.split(",")) {
            if (!region.trim().isEmpty()) {
                regions.add(region.trim());
            }
        }
        // jclouds models us-east-1 as "us-standard"
        if (regions.contains("us-standard")) {
            regions.add("us-east-1");
        }
        return Collections.unmodifiableSet(regions);
    }

    @Override
    protected String getContainer() {
        return properties.getValue(Properties.BUCKET);
    }
    
    @Override
    protected String getRootFolder() {
        return properties.getValue(Properties.ROOT_FOLDER);
    }

    @Override
    protected boolean supportsUploadMultipart() {
        return true;
    }

    @Override
    protected boolean supportsUploadStream() {
        return false;
    }
    
    // TODO: Remove this override and use the super implementation once 
    // jclouds supports adding parameters to signed requests.
    //   https://issues.apache.org/jira/browse/JCLOUDS-1016
    @Override
    public boolean supportsRedirectDelegation() {
        return false;
    }
    
    @Override
    public void putDocument(String path, InputStream inputStream, String contentType) {
        Boolean encryptionEnabled = "Yes".equals(properties.getValue(Properties.ENCRYPT_FILES));
        if (encryptionEnabled) {
            path = getFullPath(path);
            try (
                BlobStoreContext context = buildBlobStoreContext()
            ) { 
                // Obtain the S3 Client from the context
                AWSS3Client s3Client = context.unwrapApi(AWSS3Client.class);

                try {
                    // Write the file to a temorary location
                    Path tempFile = Files.createTempFile("kinetic-filehub", ".tmp");
                    IOUtils.copyLarge(inputStream, new FileOutputStream(tempFile.toFile()));

                    // Set the content type/length metadata
                    MutableContentMetadata md = new BaseMutableContentMetadata();
                    md.setContentLength(Files.size(tempFile));
                    md.setContentType(contentType);

                    // Create the S3 Object
                    S3Object s3Object = s3Client.newS3Object();
                    s3Object.setPayload(new FileInputStream(tempFile.toFile()));
                    s3Object.getMetadata().setKey(path);
                    s3Object.getPayload().setContentMetadata(md);

                    // Put the encrypted object to s3
                    s3Client.putObject(getContainer(), s3Object);
                    // Delete the tempfile
                    tempFile.toFile().delete();
                } catch (Exception e) {
                    throw new RuntimeException("Unable to stream file", e);
                }
            }
        } else {
            super.putDocument(path, inputStream, contentType);
        }
    }
    
    @Override
    public String getRedirectDelegationUrl(String path, String friendlyFilename) {
        // Declare the result
        String result;
        
        // Build the redirect delegation url
        try (
            BlobStoreContext context = buildBlobStoreContext()
        ) {
            // Build the pre signed request valid for 5 seconds
            HttpRequest request = context.getSigner().signGetBlob(
                getContainer(), path, 5);

            // Add the S3 path parameter to set the Content-Disposition header so the downloaded attachment
            // has the original file name instead of the random file name it is stored as.
            // http://docs.aws.amazon.com/AmazonS3/latest/API/RESTObjectGET.html#RESTObjectGET-requests
            //
            // NOTE: Apparently not yet possible (2016-01-07) to add this using jclouds:
            //   https://issues.apache.org/jira/browse/JCLOUDS-1016
//            result = request.getEndpoint().toString()
//                + "&response-content-disposition=inline;filename="
//                + UrlEscapers.urlFragmentEscaper().escape(friendlyFilename);
            
            // Set the result
            result = request.getEndpoint().toString();
        }
        // Return the result
        return result;
    }
}
