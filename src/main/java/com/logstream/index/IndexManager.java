package com.logstream.index;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexCommit;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.SearcherFactory;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.MMapDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Manages Lucene IndexWriter and SearcherManager lifecycle for near-real-time search.
 * Thread-safe: IndexWriter operations are serialized via internal lock; SearcherManager
 * handles concurrent readers with automatic refresh.
 */
public final class IndexManager implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(IndexManager.class);

    private final Directory directory;
    private final IndexWriter writer;
    private final SearcherManager searcherManager;
    private final StandardAnalyzer analyzer;
    private final ReentrantReadWriteLock writeLock = new ReentrantReadWriteLock();
    private volatile boolean closed = false;

    private IndexManager(Directory directory, IndexWriter writer, SearcherManager searcherManager, StandardAnalyzer analyzer) {
        this.directory = directory;
        this.writer = writer;
        this.searcherManager = searcherManager;
        this.analyzer = analyzer;
    }

    /**
     * Creates a new IndexManager with the given index path and configuration.
     *
     * @param indexPath path to the Lucene index directory
     * @param ramBufferMB RAM buffer size in MB for IndexWriter
     * @param maxBufferedDocs maximum buffered documents before flush
     * @return initialized IndexManager
     * @throws IOException if index cannot be opened/created
     */
    public static IndexManager create(Path indexPath, int ramBufferMB, int maxBufferedDocs) throws IOException {
        Directory directory = new MMapDirectory(indexPath);
        StandardAnalyzer analyzer = new StandardAnalyzer();

        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setRAMBufferSizeMB(ramBufferMB);
        config.setMaxBufferedDocs(maxBufferedDocs);
        config.setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);
        // Use default codec (Lucene90) with best compression
        config.setCodec(org.apache.lucene.codecs.Codec.getDefault());

        IndexWriter writer = new IndexWriter(directory, config);

        SearcherManager searcherManager = new SearcherManager(writer, true, false, new SearcherFactory());

        logger.info("Lucene index initialized at {} (ramBufferMB={}, maxBufferedDocs={})",
                indexPath, ramBufferMB, maxBufferedDocs);

        return new IndexManager(directory, writer, searcherManager, analyzer);
    }

    /**
     * Executes a write operation with exclusive lock.
     * Use for addDocument, updateDocument, deleteDocuments, commit, etc.
     *
     * @param operation the write operation to execute
     * @throws IOException if the operation fails
     * @throws IllegalStateException if the manager is closed
     */
    public void write(WriteOperation operation) throws IOException {
        if (closed) {
            throw new IllegalStateException("IndexManager is closed");
        }
        writeLock.writeLock().lock();
        try {
            operation.execute(writer);
        } finally {
            writeLock.writeLock().unlock();
        }
    }

    /**
     * Executes a read operation with a near-real-time IndexSearcher.
     * The searcher is automatically released back to the manager.
     *
     * @param operation the search operation to execute
     * @param <T> the result type
     * @return the result of the search operation
     * @throws IOException if searcher acquisition or operation fails
     * @throws IllegalStateException if the manager is closed
     */
    public <T> T search(SearchOperation<T> operation) throws IOException {
        if (closed) {
            throw new IllegalStateException("IndexManager is closed");
        }
        IndexSearcher searcher = searcherManager.acquire();
        try {
            // Trigger a refresh to get latest changes (NRT)
            searcherManager.maybeRefresh();
            return operation.execute(searcher);
        } finally {
            searcherManager.release(searcher);
        }
    }

    /**
     * Commits all pending changes to the index, making them durable.
     * Also triggers a refresh on the SearcherManager.
     *
     * @throws IOException if commit fails
     */
    public void commit() throws IOException {
        writeLock.writeLock().lock();
        try {
            writer.commit();
            searcherManager.maybeRefresh();
            logger.debug("Index committed and searcher refreshed");
        } finally {
            writeLock.writeLock().unlock();
        }
    }

    /**
     * Forces a merge of index segments. Use sparingly (e.g., during maintenance).
     *
     * @param maxNumSegments maximum number of segments to merge to
     * @throws IOException if merge fails
     */
    public void forceMerge(int maxNumSegments) throws IOException {
        writeLock.writeLock().lock();
        try {
            writer.forceMerge(maxNumSegments);
            searcherManager.maybeRefresh();
            logger.info("Index force-merged to {} segments", maxNumSegments);
        } finally {
            writeLock.writeLock().unlock();
        }
    }

    /**
     * Returns the number of documents in the index (approximate, includes deleted docs until merge).
     */
    public long numDocs() throws IOException {
        return search(searcher -> searcher.getIndexReader().numDocs());
    }

    /**
     * Returns the StandardAnalyzer used for indexing and query parsing.
     */
    public StandardAnalyzer getAnalyzer() {
        return analyzer;
    }

    /**
     * Returns the underlying Directory for advanced operations.
     */
    public Directory getDirectory() {
        return directory;
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        writeLock.writeLock().lock();
        try {
            // Close searcher manager first (releases all searchers)
            searcherManager.close();
            // Close writer (commits if not already)
            writer.close();
            // Close directory
            directory.close();
            analyzer.close();
            logger.info("Lucene index closed");
        } finally {
            writeLock.writeLock().unlock();
        }
    }

    /**
     * Functional interface for write operations on IndexWriter.
     */
    @FunctionalInterface
    public interface WriteOperation {
        void execute(IndexWriter writer) throws IOException;
    }

    /**
     * Functional interface for search operations on IndexSearcher.
     */
    @FunctionalInterface
    public interface SearchOperation<T> {
        T execute(IndexSearcher searcher) throws IOException;
    }
}