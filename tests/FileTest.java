package in.picswipe.studio;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
public class FileTest{
 static int n=0;
 static void ok(boolean result){if(!result)throw new AssertionError("Check "+n);n++;}
 public static void main(String[] args)throws Exception{
 Path dir=Files.createTempDirectory("picswipe-");
 try{
 Path pdf=dir.resolve("Bill.pdf");byte[] bytes={1,0,77,88};
 Files.write(pdf,bytes);
 Path txt=dir.resolve("Readme.txt");Files.write(txt,"Read me".getBytes(UTF_8));
 Path csv=dir.resolve("Example.csv");Files.write(csv,"Name,Value\n\"With, comma\",567\n".getBytes(UTF_8));
 Files.write(dir.resolve("clip.mp4"),bytes);
 Path hidden=Files.createDirectory(dir.resolve(".private"));Files.write(hidden.resolve("Hidden.pdf"),bytes);
 Files.createSymbolicLink(dir.resolve("ref.pdf"),pdf);
 ok(DocStore.scan(dir.toFile(),false,0).size()==3);
 ok(DocStore.scan(dir.toFile(),false,1).size()==1);
 ok(DocStore.scan(dir.toFile(),false,2).size()==1);
 ok(DocStore.scan(dir.toFile(),false,3).size()==1);
 DocStore.Entry entry=new DocStore.Entry(pdf.toFile());
 File moved=DocStore.move(entry,false);ok(!Files.exists(pdf)&&moved.exists());
 ok(DocStore.scan(dir.toFile(),true,0).size()==1);
 ok(DocStore.scan(dir.toFile(),false,1).size()==0);
 Files.write(pdf,new byte[]{5});
 try{DocStore.move(new DocStore.Entry(moved),true);throw new AssertionError("overwrote");}catch(FileAlreadyExistsException correct){ok(Files.readAllBytes(pdf)[0]==5);}
 Files.delete(pdf);ok(DocStore.move(new DocStore.Entry(moved),true).equals(pdf.toFile()));ok(Arrays.equals(bytes,Files.readAllBytes(pdf)));
 entry=new DocStore.Entry(pdf.toFile());Files.write(pdf,new byte[]{99});
 try{DocStore.move(entry,false);throw new AssertionError("stale");}catch(IOException expected){ok(Files.exists(pdf));}
 ok(Office.read(csv.toFile(),0).rows.get(1)[0].equals("With, comma"));
 ok(Office.read(txt.toFile(),0).text.equals("Read me"));
 Path sheet=dir.resolve("workbook.xlsx");
 try(ZipOutputStream z=new ZipOutputStream(Files.newOutputStream(sheet))){
 xml(z,"xl/workbook.xml","<workbook><sheets><sheet name='Example' id='12'/></sheets></workbook>");
 xml(z,"xl/sharedStrings.xml","<sst><si><t>Item &amp; code</t></si></sst>");
 xml(z,"xl/worksheets/sheet1.xml","<worksheet><sheetData><row><c r='A1' t='s'><v>0</v></c><c r='C1'><v>560</v></c></row></sheetData></worksheet>");
 }
 Office.Page page=Office.read(sheet.toFile(),0);ok(page.name.equals("Example"));ok(page.rows.size()==1);
 ok(page.rows.get(0)[2].equals("560"));ok(page.rows.get(0)[0].equals("Item & code"));
 Path doc=dir.resolve("note.docx");
 try(ZipOutputStream z=new ZipOutputStream(Files.newOutputStream(doc))){
 xml(z,"word/document.xml","<body><p><t>Hello</t></p><p><t>World</t></p></body>");
 }
 ok(Office.read(doc.toFile(),0).text.equals("Hello\nWorld"));
 ok(Office.kind("x.ZIP")==0);ok(Office.kind("file.XLS")==2);
 System.out.println("PASS "+n+" file, preview and restore checks");
 }finally{try(java.util.stream.Stream<Path> s=Files.walk(dir)){s.sorted(Collections.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException e){throw new RuntimeException(e);}});}}
 }
 static void xml(ZipOutputStream zip,String path,String data)throws IOException{zip.putNextEntry(new ZipEntry(path));zip.write(data.getBytes(UTF_8));zip.closeEntry();}
}
