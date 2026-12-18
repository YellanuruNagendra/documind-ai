package com.documind.collection;

import java.util.UUID;
import com.documind.collection.CollectionDtos.*;
import com.documind.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CollectionService {
    private final CollectionRepository repository;
    private final com.documind.document.DocumentDeletionService deletion;
    public CollectionService(CollectionRepository repository,com.documind.document.DocumentDeletionService deletion) {
        this.repository=repository;this.deletion=deletion;
    }
    @Transactional(readOnly=true) public Page list(UUID owner,int page,int size) {
        return new Page(repository.list(owner,size,(long)page*size),page,size,repository.count(owner));
    }
    public CollectionDtos.Collection get(UUID owner,UUID id) { return repository.find(id,owner).orElseThrow(ApiException::notFound); }
    @Transactional public CollectionDtos.Collection create(UUID owner,Input input) {
        UUID id=UUID.randomUUID(); repository.insert(id,owner,input); return get(owner,id);
    }
    @Transactional public CollectionDtos.Collection update(UUID owner,UUID id,Input input) {
        if (repository.update(id,owner,input)==0) throw ApiException.notFound();
        return get(owner,id);
    }
    public void delete(UUID owner,UUID id) { deletion.deleteCollection(owner,id); }
}
