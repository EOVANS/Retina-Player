package is.xyz.mpv;

import android.net.Uri;
import android.view.View;

import androidx.annotation.NonNull;

import is.xyz.filepicker.DocumentPickerFragment;
import java.util.List;

public class MPVDocumentPickerFragment extends DocumentPickerFragment {
    private final boolean showNomedia;

    public MPVDocumentPickerFragment(@NonNull Uri root, boolean showNomedia) {
        super(root);
        this.showNomedia = showNomedia;
    }

    @Override
    protected boolean showDirectoryContents(@NonNull List<Document> documents) {
        if (showNomedia) return true;
        for (Document document : documents)
            if (document.getDisplayName().equals(".nomedia")) return false;
        return true;
    }

    @Override
    public void onClickCheckable(@NonNull View view, @NonNull FileViewHolder vh) {
        mListener.onDocumentPicked(vh.file, false);
    }

    @Override
    public boolean onLongClickCheckable(@NonNull View view, @NonNull DirViewHolder vh) {
        mListener.onDocumentPicked(vh.file, true);
        return true;
    }

    public boolean isBackTop() {
        return mCurrentPath.equals(getRoot());
    }
}
