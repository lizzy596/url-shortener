# three project versions

The Greenfield version in workspace/url-shortener/greenfield/ creates the url shortener service from scratch. 
It created the endpoints for:  shortening URLs, resolving redirects, and inspecting link statistics.
It also created the SQLite schema, JDBC data access layer, URL validation, collision-avoidant short-code generation, 
integration tests in UrlServiceIntegrationTest, 
and the initial RELEASE_SUMMARY.json.

The Brownfield version in workspace/url-shortener/brownfield/ builds directly on top of the greenfield version while being backwards compatible. 
It adds link expiration handling and schema updates so expired URLs return HTTP 410 Gone. It adds password protection, updated pom.xml dependencies, 
and updated click tracking to atomic conditional updates. It also added database migrations under src/main/resources/db/migrations/, 
expanded the UrlServiceIntegrationTest.java, generated docs/, and updated the RELEASE_SUMMARY.json

The Ambiguous version in workspace/url-shortener/ambiguous/ hardens the baseline URL shortener for production by adding abuse protections while preserving existing API routes. 
It adds strict HTTP/HTTPS destination URI validation on link creation. Invalid ports return HTTP 400 without persisting. 
It includes in-memory and per-IP token-bucket rate limiter on POST /api/links that throttles excessive requests with HTTP 429 and a Retry-After header. 
It also extends the SQLite links schema with a disabled flag checked on every redirect (returns 404 without a Location header for disabled links) 
and has an authenticated POST /api/admin/links/{code}/disable endpoint, validated in constant time against a configured X-Admin-API-Key. 
It includes updated integration tests, documentation, and RELEASE_SUMMARY.json.