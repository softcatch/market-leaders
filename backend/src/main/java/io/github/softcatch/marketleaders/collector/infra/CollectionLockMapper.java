package io.github.softcatch.marketleaders.collector.infra;

import org.apache.ibatis.annotations.Mapper;

/** 세션 잠금이라 잡은 연결에서만 풀 수 있다. 주입받지 말고 {@link PostgresCollectionLock}의 SqlSession으로만 쓴다. */
@Mapper
interface CollectionLockMapper {

    boolean tryLock(long key);

    boolean unlock(long key);
}
