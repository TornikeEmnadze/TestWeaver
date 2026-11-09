# Foundation fixture v1
This is manually authored synthetic context for Milestone 0; no business service exists yet.
prepareResource produces resourceId, a string identifier for a newly prepared resource.
useResource consumes resourceId and requires prepareResource unless a future approved fixture supplies it.
Rule resource-exists: the resource must exist before useResource.
Named DB check resource-by-id is a future approved mapping placeholder; no SQL is executable in Milestone 0.
These facts are not deposit or library business requirements and must not be used as evaluation evidence.
