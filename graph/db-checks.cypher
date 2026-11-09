MATCH path=(op:Fact:Operation {projectId:$projectId,snapshotId:$snapshotId,id:$operationId})<-[:APPLIES_TO]-(rule:Fact:BusinessRule)-[:VERIFIED_BY]->(check:Fact:DbCheck)
WHERE all(n IN nodes(path) WHERE n.projectId=$projectId AND n.snapshotId=$snapshotId AND n.reviewStatus='APPROVED')
  AND all(r IN relationships(path) WHERE r.projectId=$projectId AND r.snapshotId=$snapshotId AND r.reviewStatus='APPROVED')
RETURN [n IN nodes(path) | properties(n)] AS nodes, [r IN relationships(path) | properties(r)] AS edges
ORDER BY rule.id, check.id LIMIT 101
