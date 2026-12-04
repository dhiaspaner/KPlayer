import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVAssetResourceLoadingRequest
import platform.Foundation.NSData
import platform.darwin.NSObject

class TestResourceLoaderDelegate(
    private val videoBytes: ByteArray,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {

    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        val contentRequest = shouldWaitForLoadingOfRequestedResource.contentInformationRequest
        val dataRequest = shouldWaitForLoadingOfRequestedResource.dataRequest

        contentRequest?.setContentType(contentType = "public.mpeg-4")
        contentRequest?.setContentLength(contentLength = videoBytes.size.toLong())
        contentRequest?.setByteRangeAccessSupported(byteRangeAccessSupported = true)

        if (dataRequest != null) {
            val size = videoBytes.size.toLong()
            val start = dataRequest.currentOffset.coerceIn(minimumValue = 0L, maximumValue = size).toInt()
            val end = if (dataRequest.requestsAllDataToEndOfResource) size.toInt()
                else start + minOf(a = dataRequest.requestedLength.toLong(), b = size - start).toInt()
            if (start < end) {
                dataRequest.respondWithData(data = videoBytes.copyOfRange(fromIndex = start, toIndex = end).toNSData())
            }
        }

        shouldWaitForLoadingOfRequestedResource.finishLoading()
        return true
    }
}

class TestVideoBytesLoader(
    private val videoBytes: ByteArray,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {

    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        val contentRequest = shouldWaitForLoadingOfRequestedResource.contentInformationRequest
        val dataRequest = shouldWaitForLoadingOfRequestedResource.dataRequest

        // AVFoundation's first call is content-info only (dataRequest == null).
        // Returning false here makes AVFoundation give up immediately — always return true.
        contentRequest?.setContentType(contentType = "public.mpeg-4") // UTI, not MIME type
        contentRequest?.setContentLength(contentLength = videoBytes.size.toLong())
        contentRequest?.setByteRangeAccessSupported(byteRangeAccessSupported = true)

        // Subsequent calls carry a data request; serve only the requested byte range.
        // The moov atom of this file is at the end, so AVPlayer will issue a late
        // range request to seek there — we must handle every offset correctly.
        if (dataRequest != null) {
            val size = videoBytes.size.toLong()
            val start = dataRequest.currentOffset.coerceIn(minimumValue = 0L, maximumValue = size).toInt()
            // requestedOffset + requestedLength can exceed Long.MAX_VALUE for open-ended
            // requests; clamp via minOf before converting to Int.
            val end = if (dataRequest.requestsAllDataToEndOfResource) size.toInt()
                else start + minOf(a = dataRequest.requestedLength.toLong(), b = size - start).toInt()
            if (start < end) {
                dataRequest.respondWithData(data = videoBytes.copyOfRange(fromIndex = start, toIndex = end).toNSData())
            }
        }

        shouldWaitForLoadingOfRequestedResource.finishLoading()
        return true
    }
}