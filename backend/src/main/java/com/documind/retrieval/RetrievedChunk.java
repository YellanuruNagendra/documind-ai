package com.documind.retrieval;

import java.util.Set;
import java.util.UUID;

public record RetrievedChunk(UUID id,UUID documentId,UUID collectionId,UUID ownerId,String documentName,
        String checksum,String text,int pageStart,int pageEnd,int pageCount,String pageKind,
        String embeddingProvider,String embeddingModel,int dimensions,double similarity) {
    public boolean validFor(UUID owner,UUID collection,String provider,String model,int dimensions) {
        return id!=null && documentId!=null && owner.equals(ownerId) && collection.equals(collectionId)
                && documentName!=null && !documentName.isBlank() && checksum!=null && text!=null && !text.isBlank()
                && pageStart>=1 && pageEnd>=pageStart && pageEnd<=pageCount
                && Set.of("ORIGINAL_PDF","TEXT_PREVIEW").contains(pageKind==null?"":pageKind)
                && provider.equals(embeddingProvider) && model.equals(embeddingModel) && dimensions==this.dimensions
                && Double.isFinite(similarity);
    }
    public boolean sameSource(RetrievedChunk current) {
        return current!=null && id.equals(current.id) && documentId.equals(current.documentId)
                && collectionId.equals(current.collectionId) && ownerId.equals(current.ownerId)
                && documentName.equals(current.documentName) && checksum.equals(current.checksum) && text.equals(current.text)
                && pageStart==current.pageStart && pageEnd==current.pageEnd && pageCount==current.pageCount
                && pageKind.equals(current.pageKind) && embeddingProvider.equals(current.embeddingProvider)
                && embeddingModel.equals(current.embeddingModel) && dimensions==current.dimensions;
    }
}
