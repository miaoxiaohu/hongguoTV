package com.hongguotv.core

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress

/**
 * How much of a range the server is allowed to answer with, and what a read before the stream
 * is ready says.
 *
 * RFC 7233 lets a server answer a range request with a shorter range than the one that was
 * asked for. The old code compared the answer with the request byte for byte, so such a
 * server failed the whole episode. The bytes still have to be the ones that were asked for, in
 * order and without a gap - so a short answer is followed, and a range that starts somewhere
 * else is still refused.
 */
class RemoteVideoRangeTest {
    private fun box(type: String, body: ByteArray)=be32(body.size+8)+type.toByteArray()+body
    private fun video(size: Int): ByteArray {
        val head=box("ftyp","isom0000".toByteArray())+box("moov",byteArrayOf())
        return head+ByteArray(size-head.size) { (it%239).toByte() }
    }
    /** A server that answers with at most [cap] bytes, and that may lie about the range. */
    private class RangeServer(val data: ByteArray,val cap: Int,val lying: Boolean=false) {
        /** The range the server actually answered with, not the one that was asked for. */
        val served=java.util.Collections.synchronizedList(mutableListOf<IntArray>())
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        init {
            server.createContext("/video") { exchange ->
                val range=exchange.requestHeaders.getFirst("Range")
                val (start,requested)=range.removePrefix("bytes=").split('-').map(String::toInt)
                val end=minOf(minOf(requested,start+cap-1),data.lastIndex)
                val bytes=data.copyOfRange(start,end+1)
                val reported=if(lying) start+1 else start
                served+=intArrayOf(start,end)
                exchange.responseHeaders.add("Content-Range","bytes $reported-$end/${data.size}")
                exchange.sendResponseHeaders(206,bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }
        val url get()="http://127.0.0.1:${server.address.port}/video"
        fun stop()=server.stop(0)
    }
    private fun withServer(data: ByteArray,cap: Int,lying: Boolean=false,body: (RangeServer,OkHttpClient)->Unit) {
        val server=RangeServer(data,cap,lying); val client=OkHttpClient()
        try { body(server,client) } finally { server.stop(); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdownNow() }
    }

    @Test fun `a server that answers with less than asked for is followed to the end of the range`() {
        val data=video(2*1024*1024)
        withServer(data,16*1024) { server,client ->
            val remote=RemoteVideo(client,StreamInfo(server.url,null,"720P")).warm()
            // Past the warmed prefix, so the bytes have to come off the wire.
            val bytes=remote.read(1_000_000,100_000)
            assertEquals(100_000,bytes.size)
            assertArrayEquals(data.copyOfRange(1_000_000,1_100_000),bytes)
            // The ranges that came back follow one another without a gap and without a jump
            // backwards, and they cover exactly the bytes that were read.
            val asked=server.served.toList()
            asked.forEachIndexed { index,pair ->
                assertTrue(pair[0]<=pair[1])
                if(index>0) assertEquals("the range continued where the last one stopped",asked[index-1][1]+1,pair[0])
            }
            assertEquals(1_099_999,asked.last()[1])
            assertTrue("the short answer was continued rather than taken as the whole range",asked.size>1)
            remote.close()
        }
    }

    @Test fun `a range that does not start where it was asked to is still refused`() {
        val data=video(1024*1024)
        withServer(data,64*1024,lying=true) { server,client ->
            val remote=RemoteVideo(client,StreamInfo(server.url,null,"720P"))
            val failure=assertThrows(IOException::class.java) { remote.prepare() }
            assertTrue(failure.message!!.contains("范围不匹配"))
            remote.close()
        }
    }

    @Test fun `reading before the stream is prepared says so instead of returning nothing`() {
        val data=video(1024*1024)
        withServer(data,64*1024) { server,client ->
            val remote=RemoteVideo(client,StreamInfo(server.url,null,"720P"))
            assertEquals(0L,remote.total)
            // The old answer was an empty array, which the player turned into a generic
            // "the episode ended early" and the user saw as a playback failure.
            val failure=assertThrows(IOException::class.java) { remote.read(0,1024) }
            assertTrue(failure.message!!.contains("尚未准备"))
            remote.prepare()
            assertTrue(remote.total>0)
            assertEquals(1024,remote.read(0,1024).size)
            remote.close()
        }
    }

    @Test fun `transient 502 on a chunk retries and completes without tearing down playback`() {
        val data=video(1024*1024)
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val hits=java.util.concurrent.atomic.AtomicInteger(0)
        server.createContext("/video") { exchange ->
            val n=hits.incrementAndGet()
            if(n==2) {
                exchange.sendResponseHeaders(502,-1)
                exchange.close()
                return@createContext
            }
            val range=exchange.requestHeaders.getFirst("Range")
            val (start,requested)=range.removePrefix("bytes=").split('-').map(String::toInt)
            val end=minOf(requested,data.lastIndex)
            val bytes=data.copyOfRange(start,end+1)
            exchange.responseHeaders.add("Content-Range","bytes $start-$end/${data.size}")
            exchange.sendResponseHeaders(206,bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client=OkHttpClient()
        try {
            val url="http://127.0.0.1:${server.address.port}/video"
            val remote=RemoteVideo(client,StreamInfo(url,null,"1080P")).prepare()
            // Read past 256 KiB prefix: 2nd request gets 502, automatic chunk retry succeeds on 3rd.
            val chunk=remote.read(256*1024L,64*1024)
            assertArrayEquals(data.copyOfRange(256*1024,320*1024),chunk)
            assertEquals(3,hits.get())
            remote.close()
        } finally { server.stop(0); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdownNow() }
    }

    @Test fun `expired or failing primary CDN fails over to backupUrl seamlessly`() {
        val data=video(1024*1024)
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val primaryHits=java.util.concurrent.atomic.AtomicInteger(0)
        val backupHits=java.util.concurrent.atomic.AtomicInteger(0)
        fun serveRange(exchange: com.sun.net.httpserver.HttpExchange) {
            val range=exchange.requestHeaders.getFirst("Range")
            val (start,requested)=range.removePrefix("bytes=").split('-').map(String::toInt)
            val end=minOf(requested,data.lastIndex)
            val bytes=data.copyOfRange(start,end+1)
            exchange.responseHeaders.add("Content-Range","bytes $start-$end/${data.size}")
            exchange.sendResponseHeaders(206,bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/primary") { exchange ->
            if(primaryHits.incrementAndGet()>=2) {
                exchange.sendResponseHeaders(403,-1); exchange.close()
            } else serveRange(exchange)
        }
        server.createContext("/backup") { exchange ->
            backupHits.incrementAndGet(); serveRange(exchange)
        }
        server.start()
        val client=OkHttpClient()
        try {
            val base="http://127.0.0.1:${server.address.port}"
            val remote=RemoteVideo(client,StreamInfo("$base/primary",null,"1080P","$base/backup")).prepare()
            val chunk=remote.read(256*1024L,64*1024)
            assertArrayEquals(data.copyOfRange(256*1024,320*1024),chunk)
            // Subsequent read stays on backupUrl without hitting expired primary again.
            val next=remote.read(320*1024L,32*1024)
            assertArrayEquals(data.copyOfRange(320*1024,352*1024),next)
            assertEquals(2,primaryHits.get())
            assertEquals(2,backupHits.get())
            remote.close()
        } finally { server.stop(0); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdownNow() }
    }

    @Test fun `large moov beyond 256KiB is retained in prefix so initial read does not redownload it`() {
        val moovBody=ByteArray(300*1024) { (it%199).toByte() }
        val head=box("ftyp","isom0000".toByteArray())+box("moov",moovBody)
        val data=head+ByteArray(1024*1024-head.size) { (it%239).toByte() }
        withServer(data,512*1024) { server,client ->
            val remote=RemoteVideo(client,StreamInfo(server.url,null,"1080P")).prepare()
            val requestsAfterPrepare=server.served.size
            assertEquals(2,requestsAfterPrepare)
            val readHeader=remote.read(0,head.size)
            assertArrayEquals(head,readHeader)
            assertEquals("reading prepared header should not hit CDN again",requestsAfterPrepare,server.served.size)
            remote.close()
        }
    }

    @Test fun `403 with no working backup throws StreamHttpStatusException marked expired`() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/video") { exchange -> exchange.sendResponseHeaders(403,-1); exchange.close() }
        server.start()
        val client=OkHttpClient()
        try {
            val url="http://127.0.0.1:${server.address.port}/video"
            val remote=RemoteVideo(client,StreamInfo(url,null,"1080P"))
            val ex=assertThrows(StreamHttpStatusException::class.java) { remote.prepare() }
            assertEquals(403,ex.code)
            assertTrue(ex.isAddressExpired)
            assertFalse(ex.isRetryableStatus)
            remote.close()
        } finally { server.stop(0); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdownNow() }
    }
}
