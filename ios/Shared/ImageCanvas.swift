import SwiftUI

/// Draw the OCR boxes and interpret taps in image pixels. UIKit handles pinch zoom,
/// panning, and the inverse coordinate conversion, including when the window resizes.
struct ImageCanvas: UIViewRepresentable {
    let image: CGImage
    let lines: [TextLine]
    let selected: Set<Int>
    let tint: Color
    let zoomCommand: Int
    let onPick: (CGPoint, CGFloat) -> Void

    func makeUIView(context: Context) -> CanvasScrollView { CanvasScrollView(frame: .zero) }

    func updateUIView(_ view: CanvasScrollView, context: Context) {
        view.pick = onPick
        view.configure(image: image, zoomCommand: zoomCommand)
        let active = UIBezierPath(), other = UIBezierPath()
        for line in lines {
            let path = UIBezierPath(roundedRect: line.rect, cornerRadius: min(6, line.rect.height / 5))
            (selected.contains(line.id) ? active : other).append(path)
        }
        let color = UIColor(tint)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        view.active.path = active.cgPath
        view.active.strokeColor = color.withAlphaComponent(0.85).cgColor
        view.active.fillColor = color.withAlphaComponent(0.23).cgColor
        view.other.path = other.cgPath
        view.other.strokeColor = color.withAlphaComponent(0.5).cgColor
        CATransaction.commit()
    }

    final class CanvasScrollView: UIScrollView, UIScrollViewDelegate {
        private let picture = UIImageView()
        let active = CAShapeLayer(), other = CAShapeLayer()
        var pick: ((CGPoint, CGFloat) -> Void)?
        private var command = 0
        private var viewport = CGSize.zero
        private var fit: CGFloat = 1

        override init(frame: CGRect) {
            super.init(frame: frame)
            delegate = self
            contentInsetAdjustmentBehavior = .never
            addSubview(picture)
            for layer in [active, other] {
                layer.fillColor = UIColor.clear.cgColor
                picture.layer.addSublayer(layer)
            }
            addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tapped)))
        }

        required init?(coder: NSCoder) { nil }

        func configure(image: CGImage, zoomCommand: Int) {
            if picture.image?.cgImage !== image {
                minimumZoomScale = 1
                maximumZoomScale = 1
                zoomScale = 1
                picture.image = UIImage(cgImage: image)
                picture.sizeToFit()
                contentSize = picture.bounds.size
                viewport = .zero
                command = zoomCommand
                setNeedsLayout()
            } else if command != zoomCommand {
                command = zoomCommand
                setZoomScale(zoomScale > fit * 1.01 ? fit : min(maximumZoomScale, fit * 2.5), animated: true)
            }
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            let imageSize = picture.bounds.size
            guard bounds.width > 0, bounds.height > 0, imageSize.width > 0, imageSize.height > 0,
                  bounds.size != viewport else { return }
            let factor = viewport == .zero ? 1 : max(1, zoomScale / fit)
            let focus = convert(CGPoint(x: bounds.minX + viewport.width / 2, y: bounds.minY + viewport.height / 2), to: picture)
            viewport = bounds.size
            fit = min(bounds.width / imageSize.width, bounds.height / imageSize.height)
            maximumZoomScale = max(1, fit * 6)
            minimumZoomScale = fit
            zoomScale = min(fit * factor, maximumZoomScale)
            centerPicture()
            let x = min(max(0, focus.x * zoomScale - bounds.width / 2), max(0, contentSize.width - bounds.width))
            let y = min(max(0, focus.y * zoomScale - bounds.height / 2), max(0, contentSize.height - bounds.height))
            contentOffset = CGPoint(x: x, y: y)
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? { picture }
        func scrollViewDidZoom(_ scrollView: UIScrollView) { centerPicture() }

        private func centerPicture() {
            picture.center = CGPoint(x: max(bounds.width, contentSize.width) / 2,
                                     y: max(bounds.height, contentSize.height) / 2)
            active.lineWidth = 1 / zoomScale
            other.lineWidth = 1 / zoomScale
        }

        @objc private func tapped(_ tap: UITapGestureRecognizer) {
            let point = tap.location(in: picture)
            guard picture.bounds.contains(point), zoomScale > 0 else { return }
            pick?(point, zoomScale)
        }
    }
}
