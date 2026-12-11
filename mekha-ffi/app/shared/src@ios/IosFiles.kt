package com.mekha.app

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSMutableData
import platform.Foundation.NSURL
import platform.Foundation.NSValue
import platform.Foundation.setValue
import platform.Foundation.writeToFile
import platform.UIKit.popoverPresentationController
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIGraphicsBeginPDFContextToData
import platform.UIKit.UIGraphicsBeginPDFPage
import platform.UIKit.UIGraphicsEndPDFContext
import platform.UIKit.UIGraphicsGetPDFContextBounds
import platform.UIKit.UIMarkupTextPrintFormatter
import platform.UIKit.UIPasteboard
import platform.UIKit.UIPrintPageRenderer
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.valueWithCGRect
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Points (1/72 inch) from millimetres. */
private fun mm(v: Double) = v * 72 / 25.4

/** Width, height and margin in points. The print formatter cannot measure content, so a receipt gets A4's height
 *  and a long one runs onto a second 80 mm page. */
private fun Paper.size() = when (this) {
    Paper.A4 -> Triple(mm(210.0), mm(297.0), mm(12.7))
    Paper.Receipt -> Triple(mm(80.0), mm(297.0), mm(4.0))
}

/** Renders `html` to a PDF at `path` with WebKit's print formatter. Returns the page count. */
@OptIn(ExperimentalForeignApi::class)
fun renderPdf(html: String, path: String, paper: Paper): Int {
    val renderer = UIPrintPageRenderer()
    renderer.addPrintFormatter(UIMarkupTextPrintFormatter(markupText = html), startingAtPageAtIndex = 0)
    val (w, h, margin) = paper.size()
    val page = CGRectMake(0.0, 0.0, w, h)
    renderer.setValue(NSValue.valueWithCGRect(page), forKey = "paperRect")
    renderer.setValue(NSValue.valueWithCGRect(CGRectMake(margin, margin, w - 2 * margin, h - 2 * margin)), forKey = "printableRect")
    val data = NSMutableData()
    UIGraphicsBeginPDFContextToData(data, page, null)
    val pages = renderer.numberOfPages.toInt()
    for (i in 0 until pages) {
        UIGraphicsBeginPDFPage()
        renderer.drawPageAtIndex(i.toLong(), inRect = UIGraphicsGetPDFContextBounds())
    }
    UIGraphicsEndPDFContext()
    data.writeToFile(path, atomically = true)
    return pages
}

class IosFiles : Files {
    /** UIKit holds its delegate weakly; this keeps the picker's alive until it answers. */
    private var delegate: NSObject? = null

    @OptIn(ExperimentalForeignApi::class)
    private fun top(): UIViewController? {
        val window = UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .flatMap { it.windows.filterIsInstance<UIWindow>() }
            .firstOrNull { it.isKeyWindow() }
        var vc = window?.rootViewController
        while (vc?.presentedViewController != null) vc = vc.presentedViewController
        return vc
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun share(path: String) {
        val host = top() ?: return
        val sheet = UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(path)), applicationActivities = null)
        sheet.popoverPresentationController?.let { pop ->
            pop.sourceView = host.view
            host.view.bounds.useContents { pop.sourceRect = CGRectMake(size.width / 2, size.height / 2, 1.0, 1.0) }
            pop.permittedArrowDirections = 0u
        }
        host.presentViewController(sheet, animated = true, completion = null)
    }

    override fun sharePdf(html: String, name: String, paper: Paper) {
        val path = "${AppDirs.exports}/$name.pdf"
        com.mekha.ffi.writeTextFile(path, "")
        if (renderPdf(html, path, paper) > 0) share(path)
    }

    override fun pickPhoto(onPicked: (ByteArray?) -> Unit) {
        val host = top() ?: return onPicked(null)
        val config = PHPickerConfiguration().apply { filter = PHPickerFilter.imagesFilter; selectionLimit = 1 }
        val picker = PHPickerViewController(configuration = config)
        val d = object : NSObject(), PHPickerViewControllerDelegateProtocol {
            override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
                delegate = null
                picker.dismissViewControllerAnimated(true, completion = null)
                val provider = (didFinishPicking.firstOrNull() as? PHPickerResult)?.itemProvider ?: return onPicked(null)
                provider.loadDataRepresentationForTypeIdentifier("public.image") { data, _ ->
                    val bytes = data?.toByteArray()
                    dispatch_async(dispatch_get_main_queue()) { onPicked(bytes) }
                }
            }
        }
        delegate = d
        picker.delegate = d
        host.presentViewController(picker, animated = true, completion = null)
    }

    override fun pick(kind: FileKind, onPicked: (String?) -> Unit) {
        val host = top() ?: return onPicked(null)
        val types = when (kind) {
            FileKind.Json -> listOfNotNull(UTTypeJSON, UTTypePlainText)
            FileKind.Backup -> listOfNotNull(UTTypeData)
        }
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
        val d = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                delegate = null
                onPicked((didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.path)
            }

            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                delegate = null
                onPicked(null)
            }
        }
        delegate = d
        picker.delegate = d
        host.presentViewController(picker, animated = true, completion = null)
    }

    override fun copyText(text: String) {
        UIPasteboard.generalPasteboard.string = text
    }
}
