package fr.naibridge.app;
import android.content.*; import android.database.*; import android.net.Uri; import android.os.*;
public class ImageProvider extends ContentProvider {
 public boolean onCreate(){return true;}
 public String getType(Uri u){return "image/png";}
 public ParcelFileDescriptor openFile(Uri u,String mode) throws java.io.FileNotFoundException {return ParcelFileDescriptor.open(new java.io.File(getContext().getFilesDir(),"selected.png"),ParcelFileDescriptor.MODE_READ_ONLY);}
 public Cursor query(Uri u,String[] p,String s,String[] a,String o){MatrixCursor c=new MatrixCursor(new String[]{"_display_name","_size"});java.io.File f=new java.io.File(getContext().getFilesDir(),"selected.png"); c.addRow(new Object[]{"novelai-original.png",f.length()});return c;}
 public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();} public int delete(Uri u,String s,String[] a){return 0;} public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
}
