package com.antshorttv.storage;

import org.springframework.stereotype.Repository;

@Repository
class MyBatisMediaObjectStore extends MediaObjectStore {
    private final MediaObjectMapper mapper;

    MyBatisMediaObjectStore(MediaObjectMapper mapper) { this.mapper = mapper; }

    @Override MediaObjectEntity find(Long id) { return mapper.selectById(id); }
    @Override MediaObjectEntity find(MediaObjectIdentity identity, String renditionType) {
        return mapper.findForUpdate(identity, renditionType);
    }
    @Override void insert(MediaObjectEntity entity) { mapper.insert(entity); }
    @Override boolean retryFailed(Long id) { return mapper.retryFailed(id) == 1; }
    @Override void retire(MediaObjectIdentity identity) { mapper.retire(identity); }
    @Override void ready(Long id, long size, String eTag, String mimeType, int width, int height) {
        mapper.markReady(id, size, eTag, mimeType, width, height);
    }
    @Override void failed(Long id, String message) { mapper.markFailed(id, message); }
}
