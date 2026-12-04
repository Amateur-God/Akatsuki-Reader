package androidx.webgpu;

/** Runtime-only desktop stand-in for the native GPUDevice boundary used by renderer harnesses. */
public class GPUDevice {
    public GPUDevice() {
    }

    public boolean hasFeature(int feature) {
        return false;
    }
}
