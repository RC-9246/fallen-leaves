#!/usr/bin/env python3
"""Run FileIntegrity.remove against an in-memory SAF fixture, without a device.

The fixture injects changes between the review, content comparison, final path
check and deletion. It does not simulate Android URI-grant policy or UI consent.
"""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parent.parent
shared = root / "app/src/main/java/dev/pagetrim/app"
daily = root / "everyday/src/main/java/dev/pagetrim/app"
fixtures = {
    "FakeProofTest.java": """
package dev.pagetrim.app;
import android.net.Uri;
import android.database.Cursor;
import android.content.Context;
import android.system.Os;
import android.os.CancellationSignal;
import java.util.*;
import dev.pagetrim.app.FileInventory.Item;

public final class FakeProofTest {
 static final Context ctx=new Context();
 static final Map<String,Cursor> files=ctx.resolver.files;
 static Item a,b;
 static CancellationSignal stop;
 static int count;
 static void check(boolean ok){if(!ok)throw new AssertionError("fixture "+count);count++;}
 static void reset()throws Exception{
   stop=new CancellationSignal(); Os.hook=null;FileFolders.allowed=3;MemoryJournal.removed=0;StorageSpace.value.available=10;
   FileFolders.store = new android.content.SharedPreferences();
   files.clear(); byte[] bytes=new byte[273991];new Random(9).nextBytes(bytes);
   a=new Item("a.txt",bytes.length);b=new Item("b.txt",bytes.length);
   files.put(a.id,new Cursor(a.id,111,bytes,a.modified));
   files.put(b.id,new Cursor(b.id,222,bytes.clone(),b.modified));
   a.copies=b.copies=Arrays.asList(a,b);a.match=FileIntegrity.read(ctx,a,stop); b.match=FileIntegrity.read(ctx,b,stop);
 }
 static void remove(long goal,Item... selected){
   Map<Item,FileIntegrity.Proof> approved=new LinkedHashMap<>();
   for(Item i:selected)approved.put(i,i.match);
   FileIntegrity.remove(ctx,approved,goal,10,stop,m->{});
 }
 public static void main(String[] args)throws Exception{
   reset();
   List<Item> proposed=new ArrayList<>();
   FileIntegrity.suggest(a.copies,false,proposed);check(proposed.equals(Collections.singletonList(b)));
   check(files.size()==2);
   proposed.clear();a.modified++;
   FileIntegrity.suggest(a.copies,false,proposed);check(proposed.equals(Collections.singletonList(a)));
   proposed.clear();FileIntegrity.suggest(a.copies,true,proposed);check(proposed.equals(Collections.singletonList(b)));
   proposed.clear();b.writable=false;FileIntegrity.suggest(a.copies,true,proposed);check(proposed.isEmpty());
   b.match=null;FileIntegrity.suggest(a.copies,false,proposed);check(proposed.isEmpty());
   reset();List<Item> big=new ArrayList<>(a.copies);a.copies=b.copies=big;
   for(int k=0;k<50;k++){Item i=new Item("c"+k,a.size);i.match=a.match;i.copies=big;big.add(i);}
   FileIntegrity.suggest(big,false,proposed);check(proposed.isEmpty());
   big.remove(51);FileIntegrity.suggest(big,false,proposed);check(proposed.size()==50&&!proposed.contains(a));
   reset();FileIntegrity.suggest(a.copies,true,proposed);check(proposed.size()==50);
   reset();remove(0,a);check(!files.containsKey(a.id)&&files.containsKey(b.id)&&MemoryJournal.removed==1);
   reset();remove(0,a,b);check(files.size()==2&&MemoryJournal.removed==0);
   reset();files.get(a.id).data[100000]^=1;remove(0,a);check(files.size()==2);
   reset();files.get(b.id).data[100001]^=1;remove(0,a);check(files.size()==2);
   reset();files.remove(b.id);remove(0,a);check(files.containsKey(a.id));
   reset();FileFolders.allowed=1;remove(0,a);check(files.size()==2);
   reset();stop.stop=true;remove(0,a);check(files.size()==2);
   reset();Os.hook=()->stop.stop=true;remove(0,a);check(files.size()==2);
   reset();Os.hook=()->StorageSpace.value.available=31;remove(20,a);check(files.size()==2);
   reset();Os.hook=()->files.remove(b.id);remove(0,a);check(files.containsKey(a.id));
   reset();Os.hook=()->files.put(a.id,new Cursor(a.id,888,files.get(a.id).data,a.modified));remove(0,a);check(files.size()==2);
   reset();Os.hook=()->FileFolders.allowed=0;remove(0,a);check(files.size()==2);
   reset();FileProtection.change(ctx,"primary:test/a.txt",true,stop);remove(0,a);check(files.size()==2);
   reset();FileProtection.change(ctx,"primary:test",true,stop);remove(0,a);check(files.size()==2);
   reset();FileProtection.change(ctx,"primary:test/b.txt",true,stop);remove(0,a);check(files.size()==2);
   reset();FileProtection.change(ctx,"primary:test/a",true,stop);remove(0,a);check(files.size()==1);
   reset();FileProtection.change(ctx,"primary:test",true,stop);
   check(FileProtection.rules(new Context()).contains("primary:test"));
   FileProtection.change(ctx,"primary:test",false,stop);
   remove(0,a);check(files.size()==1);
   reset();FileProtection.change(ctx,"primary:test",true,stop);stop.stop=true;
   try {
     FileProtection.change(ctx,"primary:test",false,stop);
     throw new AssertionError("cancelled action");
   } catch(android.os.OperationCanceledException expected){check(true);}
   stop.stop=false;remove(0,a);check(files.size()==2);
   FileFolders.store.fail=true;
   try {
     FileProtection.change(ctx,"primary:test",false,stop);
     throw new AssertionError("commit failed");
   } catch(java.io.IOException expected){check(true);}
   remove(0,a);check(files.size()==2);
   reset();FileProtection.change(ctx,"home:Photos",true,stop);
   check(FileToolsPolicy.protectedPath(FileProtection.rules(ctx),"primary:Documents/photos/x.jpg"));
   for(int n=0;n<25;n++){
     reset();Thread t=new Thread(()->remove(0,a));t.start();remove(0,b);t.join();
     check(files.size()==1&&MemoryJournal.removed==1);
   }
   check(android.os.ParcelFileDescriptor.opened.isEmpty());
   System.out.println("Simulated provider deletion checks passed: "+count);
 }
}
""",
    "Fixtures.java": """
package dev.pagetrim.app;
import android.net.Uri;
import android.database.Cursor;
import android.system.StructStat;
import android.content.*;
class StorageReview {
 static class Item { String id; }
 static boolean sameFile(StructStat a,StructStat b){return a.st_ino==b.st_ino&&a.st_size==b.st_size&&a.st_mtime==b.st_mtime;}
 static boolean incomplete(Cursor c){return c==null;}
 static String checkTree(Context c,Uri tree){return tree.path;}
 static boolean deletable(Cursor c){return true;}
}
class FileFolders {
 static SharedPreferences store=new SharedPreferences();
 static SharedPreferences prefs(Context c){return store;}
 static int READ=1, WRITE=2, allowed=3;
 static int access(Context c, Uri tree){return allowed;}
 static int granted(Context c, Uri tree){return allowed;}
 static void invalidate(Context c){}
}
class FileInventory {
 interface Progress{void show(String message);}
 static class Item {
   Uri tree=new Uri("primary:test");
   String id,name,mime="text/plain";
   long size,modified=1770133000000L;
   boolean writable=true;
   FileIntegrity.Proof match;
   java.util.List<Item> copies;
   Item(String n, long length){name=n;id=tree.path+"/"+n;size=length;}
   Uri uri(){return new Uri(id);}
   boolean primary(){return true;}
 }
}
class StorageSpace {
 static class Capacity{long available;}
 static Capacity value=new Capacity();
 static Capacity capacity(java.io.File path){return value;}
}
class MemoryJournal { static int removed;static void files(Context c,int d,int t){removed+=d;} }
class History { static void add(Context c,String type,String note){} }
class HomeWidget { static void refreshInstalled(Context c,boolean b){} }
""",
    "android/content/ContentResolver.java": """
package android.content;
import android.database.Cursor;
import android.os.*;
import android.net.Uri;
import java.util.*;
public class ContentResolver {
 public final Map<String,Cursor> files=new java.util.concurrent.ConcurrentHashMap<>();
 public Cursor query(Uri file, String[] cols, String a, String[] b,String c,CancellationSignal d){return files.get(file.path);}
 public ParcelFileDescriptor openFileDescriptor(Uri uri,String mode,CancellationSignal stop){
   Cursor file=files.get(uri.path);
   return file==null?null:new ParcelFileDescriptor(file);
 }
}
""",
    "android/content/SharedPreferences.java": """
package android.content;
import java.util.Set;
public class SharedPreferences {
 public boolean fail;
 private Set<String> current;
 public Set<String> getStringSet(String k,Set<String> fallback){return current==null?fallback:current;}
 public Editor edit(){return new Editor();}
 public class Editor {
  Set<String> pending;
  public Editor putStringSet(String k,Set<String> v){pending=v;return this;}
  public Editor remove(String key){return this;}
  public boolean commit(){current=pending;boolean success=!fail;fail=false;return success;}
 }
}
""",
    "android/content/Context.java": """
package android.content;
import java.io.File;
public class Context {
 public ContentResolver resolver=new ContentResolver();
 public ContentResolver getContentResolver(){return resolver;}
 public File getFilesDir(){return null;}
}
""",
    "android/database/Cursor.java": """
package android.database;
import android.system.StructStat;
public class Cursor implements AutoCloseable {
 public final String path;
 public final byte[] data;
 public final StructStat stat=new StructStat();
 public Cursor(String id,long ino,byte[] file,long mtime){
   path=id; data=file; stat.st_size=file.length;stat.st_mtime=mtime / 1000;stat.st_ino=ino;
 }
 public int getCount(){return 1;}
 public boolean moveToFirst(){return true;}
 public String getString(int i){return i==0 ? path : i==1 ? path.substring(path.lastIndexOf('/')+1) : "text/plain";}
 public long getLong(int i){return i==3 ? data.length : stat.st_mtime*1000;}
 public int getInt(int i){return 1;}
 public boolean isNull(int i){return false;}
 public void close(){}
}
""",
    "android/net/Uri.java": """
package android.net;
public class Uri {
 public String path;
 public Uri(String s) {path = s;}
}
""",
    "android/os/CancellationSignal.java": """
package android.os;
public class CancellationSignal {
 public boolean stop;
 public boolean isCanceled() {return stop;}
 public void throwIfCanceled() {if(stop) throw new OperationCanceledException();}
}
""",
    "android/os/OperationCanceledException.java": """
package android.os;
public class OperationCanceledException extends RuntimeException {}
""",
    "android/os/ParcelFileDescriptor.java": """
package android.os;
import java.io.*;
import java.util.*;
import android.database.Cursor;
public class ParcelFileDescriptor implements Closeable {
 public static final Map<FileDescriptor, Cursor> opened = new java.util.concurrent.ConcurrentHashMap<>();
 final FileDescriptor fd = new FileDescriptor();
 public ParcelFileDescriptor(Cursor c) { opened.put(fd,c); }
 public FileDescriptor getFileDescriptor() {return fd;}
 public void close() throws IOException { opened.remove(fd);}
}
""",
    "android/provider/DocumentsContract.java": """
package android.provider;
import android.content.ContentResolver;
import android.net.Uri;
public final class DocumentsContract {
 public static class Document{
  public static final String COLUMN_DOCUMENT_ID="",COLUMN_DISPLAY_NAME="",COLUMN_MIME_TYPE="",COLUMN_SIZE="",COLUMN_LAST_MODIFIED="",COLUMN_FLAGS="";
  public static final int FLAG_VIRTUAL_DOCUMENT=2,FLAG_PARTIAL=4;
 }
 public static boolean deleteDocument(ContentResolver r,Uri file){return r.files.remove(file.path)!=null;}
 public static Uri buildDocumentUriUsingTree(Uri tree, String id){return new Uri(id);}
}
""",
    "android/system/ErrnoException.java": """
package android.system;
public class ErrnoException extends Exception {}
""",
    "android/system/Os.java": """
package android.system;
import java.io.*;
import android.os.ParcelFileDescriptor;
public class Os {
 public static StructStat fstat(FileDescriptor fd) throws ErrnoException {
   return ParcelFileDescriptor.opened.get(fd).stat;
 }
 public static Runnable hook;
 public static int pread(FileDescriptor fd,byte[] buf,int off,int count,long position) throws ErrnoException {
   if(hook!=null)hook.run();
   byte[] src=ParcelFileDescriptor.opened.get(fd).data;
   count=Math.min(count,19000);
   System.arraycopy(src,(int)position,buf,off,count);
   return count;
 }
}
""",
    "android/system/OsConstants.java": """
package android.system;
public class OsConstants {public static boolean S_ISREG(int mode){return mode==1;}}
""",
    "android/system/StructStat.java": """
package android.system;
public class StructStat { public int st_mode=1; public long st_size,st_ino,st_dev=1,st_mtime; }
""",
    "android/util/Base64.java": """
package android.util;
public class Base64 {
 public static final int NO_WRAP=2;
 public static String encodeToString(byte[] value,int flags){return java.util.Base64.getEncoder().encodeToString(value);}
}
""",
}

with tempfile.TemporaryDirectory() as output:
    work = Path(output)
    for name, fixture in fixtures.items():
        path = work / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(fixture, encoding="utf-8")
    subprocess.run([
        "javac", "-encoding", "UTF-8", "-d", work, *sorted(work.rglob("*.java")),
        daily / "FileIntegrity.java", daily / "FileToolsPolicy.java", daily / "FileProtection.java",
        shared / "ByteSize.java", shared / "StorageBreakdown.java", shared / "StorageReviewPolicy.java"
    ], check=True)
    subprocess.run(["java", "-cp", work, "dev.pagetrim.app.FakeProofTest"], check=True)
