// Run from the repository root on macOS with "swift scripts/export-icons.swift".
import AppKit

let files = FileManager.default
let root = files.currentDirectoryPath
let resources = "core/designsystem/src/main/res"
let android = "http://schemas.android.com/apk/res/android"
let vector = try XMLDocument(contentsOf: URL(fileURLWithPath: "\(resources)/drawable/brand_beer.xml"))
let palette = try XMLDocument(contentsOf: URL(fileURLWithPath: "\(resources)/values/brand_colors.xml"))
var colors = [String: String]()
for color in palette.rootElement()!.elements(forName: "color") {
    colors["@color/" + color.attribute(forName: "name")!.stringValue!] = color.stringValue!
}
let paths = vector.rootElement()!.elements(forName: "path").map { path in
    let fill = path.attribute(forLocalName: "fillColor", uri: android)!.stringValue!
    let data = path.attribute(forLocalName: "pathData", uri: android)!.stringValue!
    return "<path fill=\"\(colors[fill]!)\" d=\"\(data)\"/>"
}.joined()

// The mug's bounds are x=25...101, y=19...90. Center it on a dark tile so the
// foam and amber beer remain distinct at favicon sizes.
func render(_ pixels: Int, to destination: String, mac: Bool = false) throws {
    let svg = """
    <svg xmlns="http://www.w3.org/2000/svg" width="\(pixels)" height="\(pixels)" viewBox="0 0 108 108">
      <rect x="\(mac ? 6 : 0)" y="\(mac ? 6 : 0)" width="\(mac ? 96 : 108)" height="\(mac ? 96 : 108)"
            rx="\(mac ? 22 : 0)" fill="#382315"/>
      <g transform="translate(54 54) scale(\(mac ? 0.96 : 1.08)) translate(-63 -54.5)">\(paths)</g>
    </svg>
    """
    let image = NSImage(data: Data(svg.utf8))!
    let alpha: CGImageAlphaInfo = mac ? .premultipliedLast : .noneSkipLast
    let context = CGContext(data: nil, width: pixels, height: pixels, bitsPerComponent: 8,
        bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: alpha.rawValue)!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(cgContext: context, flipped: false)
    image.draw(in: NSRect(x: 0, y: 0, width: pixels, height: pixels))
    NSGraphicsContext.restoreGraphicsState()
    let bitmap = NSBitmapImageRep(cgImage: context.makeImage()!)
    try bitmap.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: destination))
}

try render(1024, to: "iosApp/BillionBeers/Assets.xcassets/AppIcon.appiconset/AppIcon.png")
let web = "web-app/src/wasmJsMain/resources"
try render(32, to: "\(web)/favicon.png")
try render(180, to: "\(web)/apple-touch-icon.png")
let iconset = files.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".iconset")
try files.createDirectory(at: iconset, withIntermediateDirectories: false)
defer { try? files.removeItem(at: iconset) }
for size in [16, 32, 128, 256, 512] {
    for scale in [1, 2] {
        let suffix = scale == 2 ? "@2x" : ""
        try render(size * scale, to: "\(iconset.path)/icon_\(size)x\(size)\(suffix).png", mac: true)
    }
}
let tool = Process()
tool.executableURL = URL(fileURLWithPath: "/usr/bin/iconutil")
tool.arguments = ["-c", "icns", iconset.path, "-o", "\(root)/desktop-app/icons/BillionBeers.icns"]
try tool.run()
tool.waitUntilExit()
precondition(tool.terminationStatus == 0)
