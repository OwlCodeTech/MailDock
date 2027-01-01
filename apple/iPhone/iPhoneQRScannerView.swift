import AVFoundation
import Foundation
import SwiftUI
import UIKit

// MARK: - Trigger Button for TransferHubView

struct IPhoneQRScannerTriggerView: View {
    let onScannedChunk: (String) -> Void
    @State private var showScanner: Bool = false

    var body: some View {
        Button {
            showScanner = true
        } label: {
            Label("打开相机扫描加密二维码", systemImage: "qrcode.viewfinder")
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 4)
        }
        .buttonStyle(.borderedProminent)
        .fullScreenCover(isPresented: $showScanner) {
            IPhoneQRScannerView(onScannedChunk: onScannedChunk)
        }
    }
}

// MARK: - Full-Screen Multi-Chunk QR Scanner

private enum CameraAuthorizationState: Equatable {
    case checking
    case authorized
    case denied
    case unavailable
}

struct IPhoneQRScannerView: View {
    let onScannedChunk: (String) -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var cameraState: CameraAuthorizationState = .checking
    @State private var torchEnabled: Bool = false
    @State private var torchAvailable: Bool = false

    @State private var collector = QrChunkCollector()
    @State private var progress: QrScanProgress = QrChunkCollector().progress
    @State private var statusBanner: String? = nil
    @State private var statusIsError: Bool = false
    @State private var isCompleteAndDismissing: Bool = false

    @State private var lastNoticePayload: String = ""
    @State private var lastNoticeAt: Date = .distantPast

    var body: some View {
        ZStack {
            Color.black
                .ignoresSafeArea()

            switch cameraState {
            case .checking:
                VStack(spacing: 12) {
                    ProgressView()
                        .tint(.white)
                    Text("正在准备相机…")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.85))
                }

            case .authorized:
                IPhoneQRCaptureCameraView(
                    torchEnabled: $torchEnabled,
                    torchAvailable: $torchAvailable,
                    isScanningPaused: isCompleteAndDismissing,
                    onQrCodeDetected: { payload in
                        handleDetectedQr(payload)
                    }
                )
                .ignoresSafeArea()

                scannerReticleOverlay

            case .denied:
                cameraPermissionDeniedView

            case .unavailable:
                cameraUnavailableView
            }

            VStack(spacing: 0) {
                topControlBar
                Spacer()
                if cameraState == .authorized {
                    bottomProgressHud
                }
            }
        }
        .task {
            await resolveCameraAuthorization()
        }
        .onDisappear {
            torchEnabled = false
        }
    }

    // MARK: - Top Control Bar

    private var topControlBar: some View {
        HStack {
            Button {
                torchEnabled = false
                dismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 38, height: 38)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("关闭扫码")

            Spacer()

            Text("扫描加密同步二维码")
                .font(.headline)
                .foregroundStyle(.white)
                .shadow(color: .black.opacity(0.5), radius: 4, x: 0, y: 1)

            Spacer()

            if cameraState == .authorized && torchAvailable {
                Button {
                    torchEnabled.toggle()
                } label: {
                    Image(systemName: torchEnabled ? "flashlight.on.fill" : "flashlight.off.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(torchEnabled ? Color.yellow : Color.white)
                        .frame(width: 38, height: 38)
                        .background(.ultraThinMaterial, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(torchEnabled ? "关闭手电筒" : "打开手电筒")
            } else {
                Color.clear
                    .frame(width: 38, height: 38)
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 14)
    }

    // MARK: - Viewfinder Reticle

    private var scannerReticleOverlay: some View {
        GeometryReader { geo in
            let side = min(geo.size.width * 0.72, 270)
            ZStack {
                Color.black.opacity(0.42)
                    .ignoresSafeArea()
                    .reverseMask {
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .frame(width: side, height: side)
                    }

                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .strokeBorder(
                        isCompleteAndDismissing ? Color.green : Color.white.opacity(0.92),
                        lineWidth: 2.5
                    )
                    .frame(width: side, height: side)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .allowsHitTesting(false)
        }
    }

    // MARK: - Multi-Chunk Progress HUD

    private var bottomProgressHud: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center, spacing: 8) {
                if progress.totalCount > 0 {
                    Image(systemName: progress.isComplete ? "checkmark.circle.fill" : "qrcode.viewfinder")
                        .foregroundStyle(progress.isComplete ? Color.green : Color.accentColor)
                    Text("已扫描 \(progress.scannedCount) / \(progress.totalCount) 片")
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                } else {
                    Image(systemName: "qrcode.viewfinder")
                        .foregroundStyle(.secondary)
                    Text("将取景框对准导出设备的 MailDock 二维码")
                        .font(.subheadline.weight(.medium))
                }

                Spacer()

                if let transferId = progress.transferId {
                    Text("#\(transferId.uppercased())")
                        .font(.caption2.monospaced().weight(.semibold))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(Color.secondary.opacity(0.16), in: Capsule())
                        .foregroundStyle(.secondary)
                }

                if progress.scannedCount > 0 && !progress.isComplete {
                    Button("重置") {
                        progress = collector.reset()
                        statusBanner = nil
                        statusIsError = false
                    }
                    .font(.caption.weight(.medium))
                    .buttonStyle(.borderless)
                }
            }

            if progress.totalCount > 0 {
                ProgressView(
                    value: Double(progress.scannedCount),
                    total: Double(max(progress.totalCount, 1))
                )
                .tint(progress.isComplete ? Color.green : Color.accentColor)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(1...progress.totalCount, id: \.self) { index in
                            let scanned = progress.scannedIndices.contains(index)
                            HStack(spacing: 3) {
                                Image(systemName: scanned ? "checkmark.circle.fill" : "circle")
                                    .font(.caption2)
                                Text("\(index)")
                                    .font(.caption2.monospacedDigit().weight(.medium))
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(
                                scanned ? Color.green.opacity(0.18) : Color.secondary.opacity(0.14),
                                in: Capsule()
                            )
                            .foregroundStyle(scanned ? Color.green : Color.secondary)
                        }
                    }
                }
            }

            if let statusBanner, !statusBanner.isEmpty {
                Text(statusBanner)
                    .font(.caption)
                    .foregroundStyle(statusIsError ? Color.orange : Color.secondary)
                    .lineLimit(2)
            }
        }
        .padding(16)
        .mailDockGlass(cornerRadius: 22)
        .padding(.horizontal, 16)
        .padding(.bottom, 22)
    }

    // MARK: - Fallback Views

    private var cameraPermissionDeniedView: some View {
        VStack(spacing: 16) {
            Image(systemName: "camera.fill")
                .font(.system(size: 44))
                .foregroundStyle(.white.opacity(0.75))

            Text("无法访问相机")
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)

            Text("请在 iOS 系统设置中允许 MailDock 使用相机，以便扫描加密同步二维码。")
                .font(.subheadline)
                .foregroundStyle(.white.opacity(0.75))
                .multilineTextAlignment(.center)

            Button {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    UIApplication.shared.open(url)
                }
            } label: {
                Label("前往系统设置", systemImage: "gear")
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
            }
            .buttonStyle(.borderedProminent)
        }
        .padding(32)
    }

    private var cameraUnavailableView: some View {
        VStack(spacing: 16) {
            Image(systemName: "video.slash.fill")
                .font(.system(size: 44))
                .foregroundStyle(.white.opacity(0.75))

            Text("未检测到可用摄像头")
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)

            Text("当前设备或模拟器不支持摄像头扫码，你可以返回导入页使用 .mdock 文件或剪贴板粘贴加密 JSON。")
                .font(.subheadline)
                .foregroundStyle(.white.opacity(0.75))
                .multilineTextAlignment(.center)

            Button("返回导入页") {
                dismiss()
            }
            .buttonStyle(.borderedProminent)
        }
        .padding(32)
    }

    // MARK: - Authorization & Chunk Handling

    @MainActor
    private func resolveCameraAuthorization() async {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        switch status {
        case .authorized:
            cameraState = AVCaptureDevice.default(for: .video) != nil ? .authorized : .unavailable
        case .notDetermined:
            let granted = await AVCaptureDevice.requestAccess(for: .video)
            if granted {
                cameraState = AVCaptureDevice.default(for: .video) != nil ? .authorized : .unavailable
            } else {
                cameraState = .denied
            }
        case .denied, .restricted:
            cameraState = .denied
        @unknown default:
            cameraState = .denied
        }
    }

    @MainActor
    private func handleDetectedQr(_ raw: String) {
        guard !isCompleteAndDismissing else { return }

        let result = collector.accept(raw)
        switch result {
        case .accepted(let next):
            progress = next
            statusIsError = false
            statusBanner = next.isComplete
                ? "所有分片扫描完成，正在返回导入…"
                : (next.totalCount > 1 ? "扫描成功，请切换到下一片二维码" : nil)
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            onScannedChunk(raw)
            if next.isComplete {
                finishAndDismiss()
            }

        case .resetAndAccepted(let next):
            progress = next
            statusIsError = false
            statusBanner = next.isComplete
                ? "所有分片扫描完成，正在返回导入…"
                : "检测到新的传输二维码，已重新计片"
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            onScannedChunk(raw)
            if next.isComplete {
                finishAndDismiss()
            }

        case .duplicate(let next):
            progress = next
            let now = Date()
            if raw != lastNoticePayload || now.timeIntervalSince(lastNoticeAt) > 1.8 {
                lastNoticePayload = raw
                lastNoticeAt = now
                statusIsError = false
                if next.totalCount > 1 {
                    statusBanner = "该分片已扫描，请切换下一片二维码"
                }
            }

        case .invalid(let reason, let next):
            progress = next
            let now = Date()
            if raw != lastNoticePayload || now.timeIntervalSince(lastNoticeAt) > 2.0 {
                lastNoticePayload = raw
                lastNoticeAt = now
                statusIsError = true
                statusBanner = reason
                UINotificationFeedbackGenerator().notificationOccurred(.warning)
            }
        }
    }

    private func finishAndDismiss() {
        isCompleteAndDismissing = true
        torchEnabled = false
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 350_000_000)
            dismiss()
        }
    }
}

private extension View {
    func reverseMask<Mask: View>(@ViewBuilder _ mask: () -> Mask) -> some View {
        self.mask {
            Rectangle()
                .overlay {
                    mask()
                        .blendMode(.destinationOut)
                }
                .compositingGroup()
        }
    }
}

// MARK: - UIViewControllerRepresentable AVFoundation Capture Bridge

private struct IPhoneQRCaptureCameraView: UIViewControllerRepresentable {
    @Binding var torchEnabled: Bool
    @Binding var torchAvailable: Bool
    let isScanningPaused: Bool
    let onQrCodeDetected: (String) -> Void

    func makeUIViewController(context: Context) -> IPhoneQRCaptureViewController {
        let controller = IPhoneQRCaptureViewController()
        controller.setOnQrCodeDetected(onQrCodeDetected)
        controller.setOnTorchAvailabilityChanged { available in
            torchAvailable = available
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: IPhoneQRCaptureViewController, context: Context) {
        uiViewController.setOnQrCodeDetected(onQrCodeDetected)
        uiViewController.setScanningPaused(isScanningPaused)
        uiViewController.setTorchEnabled(torchEnabled)
    }
}

private final class QRCaptureSessionEngine: NSObject, AVCaptureMetadataOutputObjectsDelegate {
    private let sessionQueue = DispatchQueue(label: "com.maildock.iphone.qr.session", qos: .userInitiated)
    let captureSession = AVCaptureSession()

    private var videoDevice: AVCaptureDevice?
    private var isConfigured = false
    private var desiredTorchEnabled = false

    // Accessed strictly on the main thread (delegate queue is DispatchQueue.main).
    var isScanningPaused = false
    var onQrCodeDetected: ((String) -> Void)?
    var onTorchAvailabilityChanged: ((Bool) -> Void)?
    var onSessionReady: (() -> Void)?

    func configureAndStart() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if !self.isConfigured {
                guard let device = AVCaptureDevice.default(for: .video) else {
                    DispatchQueue.main.async { [weak self] in
                        self?.onTorchAvailabilityChanged?(false)
                    }
                    return
                }
                self.videoDevice = device
                let hasTorch = device.hasTorch && device.isTorchAvailable
                DispatchQueue.main.async { [weak self] in
                    self?.onTorchAvailabilityChanged?(hasTorch)
                }

                self.captureSession.beginConfiguration()
                self.captureSession.sessionPreset = .high

                do {
                    let input = try AVCaptureDeviceInput(device: device)
                    guard self.captureSession.canAddInput(input) else {
                        self.captureSession.commitConfiguration()
                        return
                    }
                    self.captureSession.addInput(input)
                } catch {
                    self.captureSession.commitConfiguration()
                    return
                }

                let metadataOutput = AVCaptureMetadataOutput()
                guard self.captureSession.canAddOutput(metadataOutput) else {
                    self.captureSession.commitConfiguration()
                    return
                }
                self.captureSession.addOutput(metadataOutput)
                metadataOutput.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
                if metadataOutput.availableMetadataObjectTypes.contains(.qr) {
                    metadataOutput.metadataObjectTypes = [.qr]
                }

                self.captureSession.commitConfiguration()
                self.isConfigured = true
            }

            if !self.captureSession.isRunning {
                self.captureSession.startRunning()
            }
            self.applyTorchOnSessionQueue(self.desiredTorchEnabled)

            DispatchQueue.main.async { [weak self] in
                self?.onSessionReady?()
            }
        }
    }

    func stop() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.applyTorchOnSessionQueue(false)
            if self.captureSession.isRunning {
                self.captureSession.stopRunning()
            }
        }
    }

    func setTorchEnabled(_ enabled: Bool) {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.desiredTorchEnabled = enabled
            guard self.captureSession.isRunning else { return }
            self.applyTorchOnSessionQueue(enabled)
        }
    }

    deinit {
        let session = captureSession
        let device = videoDevice
        sessionQueue.async {
            if let device, device.hasTorch, device.torchMode != .off {
                do {
                    try device.lockForConfiguration()
                    device.torchMode = .off
                    device.unlockForConfiguration()
                } catch {
                    // Best-effort torch cleanup on teardown.
                }
            }
            if session.isRunning {
                session.stopRunning()
            }
        }
    }

    private func applyTorchOnSessionQueue(_ enabled: Bool) {
        guard let device = videoDevice, device.hasTorch, device.isTorchAvailable else { return }
        let targetMode: AVCaptureDevice.TorchMode = enabled ? .on : .off
        guard device.torchMode != targetMode else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = targetMode
            device.unlockForConfiguration()
        } catch {
            // Ignore transient torch lock failure.
        }
    }

    // MARK: - AVCaptureMetadataOutputObjectsDelegate

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !isScanningPaused else { return }
        for object in metadataObjects {
            guard let readable = object as? AVMetadataMachineReadableCodeObject,
                  readable.type == .qr,
                  let payload = readable.stringValue,
                  !payload.isEmpty else {
                continue
            }
            onQrCodeDetected?(payload)
            break
        }
    }
}

private final class IPhoneQRCaptureViewController: UIViewController {
    private let engine = QRCaptureSessionEngine()
    private var previewLayer: AVCaptureVideoPreviewLayer?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        let layer = AVCaptureVideoPreviewLayer(session: engine.captureSession)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer

        engine.onSessionReady = { [weak self] in
            self?.updatePreviewRotationAngle()
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        engine.configureAndStart()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        engine.stop()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
        updatePreviewRotationAngle()
    }

    func setTorchEnabled(_ enabled: Bool) {
        engine.setTorchEnabled(enabled)
    }

    func setScanningPaused(_ paused: Bool) {
        engine.isScanningPaused = paused
    }

    func setOnQrCodeDetected(_ handler: @escaping (String) -> Void) {
        engine.onQrCodeDetected = handler
    }

    func setOnTorchAvailabilityChanged(_ handler: @escaping (Bool) -> Void) {
        engine.onTorchAvailabilityChanged = handler
    }

    private func updatePreviewRotationAngle() {
        guard let connection = previewLayer?.connection else { return }
        let orientation = view.window?.windowScene?.interfaceOrientation ?? .portrait
        let angle: CGFloat
        switch orientation {
        case .portrait:
            angle = 90
        case .portraitUpsideDown:
            angle = 270
        case .landscapeLeft:
            angle = 180
        case .landscapeRight:
            angle = 0
        default:
            angle = 90
        }
        if connection.isVideoRotationAngleSupported(angle) {
            connection.videoRotationAngle = angle
        }
    }
}
