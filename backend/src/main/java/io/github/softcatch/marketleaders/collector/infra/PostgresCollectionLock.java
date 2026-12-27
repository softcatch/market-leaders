package io.github.softcatch.marketleaders.collector.infra;

import com.zaxxer.hikari.HikariDataSource;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.CollectionLockLostException;
import java.sql.Connection;
import java.sql.SQLException;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** PostgreSQL 세션 잠금. SqlSession을 직접 열어, 닫을 때까지 같은 연결을 풀에 돌려주지 않는다. */
@Component
class PostgresCollectionLock implements CollectionLock {

    private static final Logger log = LoggerFactory.getLogger(PostgresCollectionLock.class);
    /** 이 DB의 다른 advisory lock과 겹치지 않으면 되는 임의의 값. */
    private static final long KEY = 20200102;
    private static final int CHECK_SECONDS = 5;

    private final SqlSessionFactory sessions;
    private final HikariDataSource pool;

    PostgresCollectionLock(SqlSessionFactory sessions, HikariDataSource pool) {
        this.sessions = sessions;
        this.pool = pool;
    }

    @Override
    public Held acquire() {
        SqlSession session = sessions.openSession();
        try {
            if (!session.getMapper(CollectionLockMapper.class).tryLock(KEY)) {
                throw new CollectionAlreadyRunningException("다른 수집이 실행 중이라 시작하지 않는다");
            }
            return new HeldLock(session, session.getConnection());
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
    }

    private class HeldLock implements Held {

        private final SqlSession session;
        private final Connection connection;

        HeldLock(SqlSession session, Connection connection) {
            this.session = session;
            this.connection = connection;
        }

        @Override
        public void verify() {
            if (!isAlive()) {
                throw new CollectionLockLostException("잠금을 쥔 DB 연결이 끊겨 저장하지 않고 멈춘다");
            }
        }

        @Override
        public void close() {
            try (session) {
                if (!release()) {
                    log.warn("수집 잠금을 풀지 못해 DB 연결을 버린다. 연결이 끝나면 잠금도 풀린다");
                    pool.evictConnection(connection); // 잠금을 쥔 채 풀로 돌아가면 다음 수집이 계속 거절된다.
                }
            }
        }

        private boolean release() {
            try {
                return isAlive() && session.getMapper(CollectionLockMapper.class).unlock(KEY);
            } catch (RuntimeException e) {
                log.warn("수집 잠금 해제 오류", e);
                return false;
            }
        }

        /** 세션 잠금은 연결이 살아 있는 동안 유지된다. */
        private boolean isAlive() {
            try {
                return connection.isValid(CHECK_SECONDS);
            } catch (SQLException e) {
                return false;
            }
        }
    }
}
