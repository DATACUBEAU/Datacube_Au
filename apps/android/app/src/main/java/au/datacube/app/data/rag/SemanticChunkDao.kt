package au.datacube.app.data.rag

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

// Keep large passage bodies out of the hot scoring loop; retrieve only winners.
data class SemanticScoringRow(val ordinal: Int, val dimension: Int, val vectorBytes: ByteArray)
data class SemanticEvidenceRow(val ordinal: Int, val page: Int?, val text: String)

@Dao
interface SemanticChunkDao {
    @Query("SELECT * FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId ORDER BY ordinal")
    suspend fun chunks(documentId: String, modelId: String): List<SemanticVectorChunk>

    // Bound the vectors loaded into Android memory while answering a query.
    @Query("SELECT * FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId ORDER BY ordinal LIMIT :pageSize OFFSET :offset")
    suspend fun chunkPage(documentId: String, modelId: String, pageSize: Int, offset: Int): List<SemanticVectorChunk>

    @Query("SELECT sourceHash FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId LIMIT 1")
    suspend fun sourceHash(documentId: String, modelId: String): String?

    @Query("DELETE FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId")
    suspend fun clear(documentId: String, modelId: String)

    @Query("DELETE FROM local_semantic_chunks WHERE documentId = :documentId")
    suspend fun clearDocument(documentId: String)

    @Query("SELECT COUNT(*) FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId")
    suspend fun count(documentId: String, modelId: String): Int

    @Query("UPDATE local_semantic_chunks SET modelId = :activeModel WHERE documentId = :documentId AND modelId = :stagedModel")
    suspend fun publishStaged(documentId: String, stagedModel: String, activeModel: String): Int

    @Query("SELECT * FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId AND ordinal > :after ORDER BY ordinal LIMIT :pageSize")
    suspend fun chunkPageAfter(documentId: String, modelId: String, after: Int, pageSize: Int): List<SemanticVectorChunk>

    @Query("SELECT ordinal, dimension, vectorBytes FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId AND sourceHash = :sourceHash AND ordinal > :after ORDER BY ordinal LIMIT :pageSize")
    suspend fun scoringPage(documentId: String, modelId: String, sourceHash: String, after: Int, pageSize: Int): List<SemanticScoringRow>

    @Query("SELECT ordinal, page, text FROM local_semantic_chunks WHERE documentId = :documentId AND modelId = :modelId AND sourceHash = :sourceHash AND ordinal IN (:ordinals)")
    suspend fun evidenceForOrdinals(documentId: String, modelId: String, sourceHash: String, ordinals: List<Int>): List<SemanticEvidenceRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<SemanticVectorChunk>)
}
