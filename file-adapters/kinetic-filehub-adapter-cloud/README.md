# kinetic-filehub-adapter-cloud
Generic filestore implementation for interacting with common Cloud file stores (such as Amazon s3, 
Microsoft Azure, and Openstack Swift).  This adapter utilizes the jCloud http://jclouds.apache.org/ 
library to abstract the interactions with supported cloud solutions.

## Amazon s3: Region and FIPS Endpoint
- **Region** (optional): the bucket's AWS region code, e.g. `us-east-1`, `us-west-2`, `us-gov-west-1`.
  Blank lets jclouds look up the bucket's region.
- **FIPS Endpoint** (`Yes`/`No`, optional): send every request to the FIPS endpoint
  `s3-fips.<region>.amazonaws.com`. Requires Region, and a region with FIPS endpoints
  (e.g. us-gov-west-1, us-gov-east-1, us-east-1, us-east-2, us-west-1, us-west-2, ca-central-1).
- Endpoints are dot-style (`s3.<region>.amazonaws.com`). China regions (`amazonaws.com.cn`) are not supported.
- **Upgrading to 1.0.6:** the FIPS pseudo-region `fips-us-gov-west-1` (accepted by 1.0.5) is rejected.
  Set Region to `us-gov-west-1` and FIPS Endpoint to `Yes` instead.
  Before rolling back to 1.0.5 (agent 6.1.7.1), set Region back to its previous `fips-…` value
  (`fips-us-gov-west-1` or `fips-us-gov-east-1`): 1.0.5 ignores FIPS Endpoint and would silently
  use the non-FIPS `s3-us-gov-…` endpoint.

## Building
To manually build this adapter locally, run the following:  
`mvn clean install`

## Deploying to S3
To deploy this image to S3 manually, run the following.  You will need the Access Key and Secret for the IAM User that as permissions to the S3 buckets listed in the pom.xml file.

If `-SNAPSHOT` is included in the version reference, it will be published to the `snapshots/` directory, else to the `releases/` directory:  
`mvn -Diam-user-access-key-id=AN_ACCESS_KEY -Diam-user-secret-key=A_SECRET_KEY deploy`