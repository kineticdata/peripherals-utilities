package com.kineticdata.filehub.adapters.cloud;

import com.google.inject.AbstractModule;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jclouds.http.HttpCommand;
import org.jclouds.http.HttpCommandExecutorService;
import org.jclouds.http.HttpRequest;
import org.jclouds.http.HttpRequestFilter;
import org.jclouds.http.HttpResponse;
import org.jclouds.http.config.ConfiguresHttpCommandExecutorService;

/**
 * Replaces jclouds' HTTP transport with one that records each (signed) request and answers with a
 * canned S3 response, so endpoint and region routing can be tested without a network.
 */
@ConfiguresHttpCommandExecutorService
class RecordingHttpModule extends AbstractModule {

    static final String MD5_OF_HI = "49f68a5c8493ec2c0bf489821c21fc3b";

    /** A recorded request: method, URL and the region in its SigV4 credential scope. */
    static class Recorded {
        final String method;
        final URI endpoint;
        final String signingRegion;

        Recorded(String method, URI endpoint, String signingRegion) {
            this.method = method;
            this.endpoint = endpoint;
            this.signingRegion = signingRegion;
        }

        @Override
        public String toString() {
            return method + " " + endpoint + " (sigv4 " + signingRegion + ")";
        }
    }

    final List<Recorded> requests = Collections.synchronizedList(new ArrayList<Recorded>());

    /** Body of the GetBucketLocation reply ("" means us-east-1, as in S3). */
    private final String bucketLocation;

    RecordingHttpModule(String bucketLocation) {
        this.bucketLocation = bucketLocation;
    }

    @Override
    protected void configure() {
        bind(HttpCommandExecutorService.class).toInstance(new HttpCommandExecutorService() {
            @Override
            public HttpResponse invoke(HttpCommand command) {
                HttpRequest request = command.getCurrentRequest();
                for (HttpRequestFilter filter : request.getFilters()) {
                    request = filter.filter(request);
                }
                String auth = request.getFirstHeaderOrNull("Authorization");
                String region = auth == null
                    ? null : auth.replaceAll(".*Credential=[^/]+/\\d+/([^/]+)/.*", "$1");
                requests.add(new Recorded(request.getMethod(), request.getEndpoint(), region));
                return respond(request);
            }
        });
    }

    private HttpResponse respond(HttpRequest request) {
        String method = request.getMethod();
        String query = request.getEndpoint().getRawQuery();
        String path = request.getEndpoint().getPath();
        if (query != null && query.contains("location")) {
            return xml("<LocationConstraint xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\">"
                + bucketLocation + "</LocationConstraint>");
        }
        if ("GET".equals(method) && (path.isEmpty() || path.endsWith("/")
                || (query != null && (query.contains("prefix") || query.contains("delimiter"))))) {
            return xml("<ListBucketResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\">"
                + "<Name>b</Name><IsTruncated>false</IsTruncated></ListBucketResult>");
        }
        if ("POST".equals(method) && query != null && query.contains("uploads")) {
            return xml("<InitiateMultipartUploadResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\">"
                + "<Bucket>b</Bucket><Key>k</Key><UploadId>upload-1</UploadId>"
                + "</InitiateMultipartUploadResult>");
        }
        if ("POST".equals(method) && query != null && query.contains("uploadId")) {
            return xml("<CompleteMultipartUploadResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\">"
                + "<Location>l</Location><Bucket>b</Bucket><Key>k</Key><ETag>\"" + MD5_OF_HI
                + "-1\"</ETag></CompleteMultipartUploadResult>");
        }
        if ("DELETE".equals(method)) {
            return HttpResponse.builder().statusCode(204).build();
        }
        return HttpResponse.builder().statusCode(200)
            .addHeader("ETag", "\"" + MD5_OF_HI + "\"")
            .addHeader("Last-Modified", "Mon, 07 Dec 2026 12:00:00 GMT")
            .payload("hi")
            .build();
    }

    private static HttpResponse xml(String body) {
        return HttpResponse.builder().statusCode(200).payload(body).build();
    }
}
