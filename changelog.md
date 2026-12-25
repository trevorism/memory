## 0.9.5

Type-check the classes that call the Cloud Storage SDK at compile time, so an SDK upgrade that removes or renames a
method fails the build instead of failing at runtime. No runtime change.

## 0.9.4

Write an object type in a single request instead of a resumable upload, which took two round trips and allocated a
15 MiB buffer per write. A write onto an existing object type also no longer looks up the bucket first. Together these
roughly halve warm write latency.

## 0.9.3

Retry a write that loses a race inside memory. When another write to the same object type commits first, the write
re-reads the latest content and reapplies itself, up to five attempts with jittered backoff, so clients see a 409 only
for a real conflict such as an existing id, not for routine contention.

## 0.9.2

Use micronaut-utility-beans 3.0.3 (micronaut-security-utils 4.1.0): a request whose token arrives while a cold instance
is still loading the published key set waits for it instead of being rejected with 401. Start from a JDK AOT cache
trained at deploy time and compile with C1 only, so a cold instance is ready in about half the time without a burst of
compilation memory.

## 0.9.1

Read an object type's latest content instead of the generation its metadata named. A write that landed between the two
reads used to delete that generation, so the read failed with a 404 and the request returned 500; now reads see the
newer content and a racing write is refused with 409 by the existing generation precondition.

## 0.9.0

Use micronaut-utility-beans 3.0.2 and secure-http-utils 3.4.0: an app token is fetched once per process, shared by
concurrent callers, and refreshed a minute before it expires, so the acceptance suite mints one token per run instead of
one per scenario.

## 0.8.0

Upgrade to Micronaut platform 5.2.11 and Gradle 9.9.4, and run controllers on virtual threads
(`thread-selection: AUTO`), so a slow downstream call no longer holds up other requests on the instance. Libraries
aligned with the platform: micronaut-utility-beans 3.0.1. Upgraded google-auth-library-bom 1.61.0, google-cloud-storage
2.82.0 and gson 2.15.0.

## 0.7.0

Trust only auth's published key set for access tokens (micronaut-utility-beans 3.0.0): tokens signed with the former
shared HS512 key are refused, and the key set loads at startup and refreshes in the background, so requests never fetch
keys themselves.

## 0.6.0

Verify access tokens with the shared `TokenVerifier` (micronaut-utility-beans 2.3.0): RS256 tokens signed by a key in
auth's published key set are accepted alongside legacy HS512 tokens, which still need `signingKey`.

Upgrade secure-http-utils to 3.3.0.

## 0.5.1

Update a few dependencies.

## 0.5.0

Enable multi-tenancy. The bucket is now derived from the tenant claim on the caller's token:
`memory-trevorism` by default, `memory-<tenant-guid>` for a tenant. A tenant bucket is created on
first write. Listing the stored kinds now requires authentication so that it reports the caller's
own tenant.

## 0.4.0

Upgrade dependencies. 

## 0.3.0

Upgrade to Micronaut 5.0.0, Java 25, Gradle 9.x shadow plugin, and updated dependencies.

## 0.2.0

Move to cloud storage implementation to store the json files.

## 0.1.0

Initial implementation.
