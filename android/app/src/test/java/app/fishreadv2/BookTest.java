package app.fishreadv2;

import java.io.*;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.jsoup.Jsoup;
import static org.junit.Assert.*;

public class BookTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();

    @Test public void offlineRoundTrip() throws Exception {
        Book b=Book.save(folder.getRoot(),"Édition\nlocale","Bonjour ! Suite.\n\nBonne lecture.");
        Book copy=Book.load(folder.getRoot(),b.file.getName());
        assertEquals("Édition locale",Book.title(b.file));
        assertEquals(b.lines,copy.lines);
        assertEquals(3,copy.lines.size());
        assertEquals(1,(int)copy.paragraphs.get(2));
    }
    @Test public void invalidFiles(){
        assertThrows(IOException.class,()->Book.load(folder.getRoot(),"../a.txt"));
        assertThrows(IOException.class,()->new Book("Vide","  "));
        assertThrows(IOException.class,()->Book.plain(new ByteArrayInputStream(new byte[]{0,1})));
    }
    private File word(String content)throws Exception{
        File doc=folder.newFile();
        try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(doc))){
            out.putNextEntry(new ZipEntry("word/document.xml"));
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return doc;
    }
    @Test public void docxTextAndTable() throws Exception {
        String xml="<w:document xmlns:w='urn:word'><w:p><w:t>Bon</w:t><w:t>jour.</w:t></w:p>"
                +"<w:tr><w:tc><w:p><w:t>Mot</w:t></w:p></w:tc><w:tc><w:p><w:t>Définition</w:t></w:p></w:tc></w:tr></w:document>";
        String text=Book.word(word(xml));
        assertTrue(text.contains("Bonjour."));
        assertTrue(text.contains("Mot, Définition"));
    }
    @Test public void rejectWordDtd() throws Exception {
        File file=word("<!DOCTYPE d><d/>");
        assertThrows(IOException.class,()->Book.word(file));
    }
    @Test public void onlyPublicLinks() throws Exception {
        assertNull(WebArticle.link("Texte ordinaire"));
        assertEquals("https://exemple.ca/article",WebArticle.link("Mon titre\nhttps://exemple.ca/article"));
        assertThrows(IOException.class,()->WebArticle.target("http://site.test"));
        assertThrows(IOException.class,()->WebArticle.target("https://user@site.test"));
        for(String ip:new String[]{"127.0.0.1","10.0.0.1","::1","192.168.0.1","169.254.1.1","fd00::1"})
            assertFalse(WebArticle.publicAddress(InetAddress.getByName(ip)));
    }
    @Test public void article(){
        String text="Le projet continue. Voici une introduction à la lecture d’un article sur un téléphone, avec un texte suffisamment long.";
        String page="<nav>Sommaire</nav><article><h2>Titre</h2><p>"+text+"</p><footer>Pied de page</footer>"+
                "<script>secret</script><ul><li>Dernier point</li></ul></article>";
        try{
            String body=WebArticle.extract(Jsoup.parse(page));
            assertTrue(body.contains(text));
            assertTrue(body.contains("Dernier point"));
            assertFalse(body.contains("Sommaire") || body.contains("secret") || body.contains("Pied de page"));
        }catch(IOException ex){fail(ex.getMessage());}
        assertThrows(IOException.class,()->WebArticle.extract(Jsoup.parse("<main></main>")));
    }
    @Test public void skipLanguagePickerAndWikiNotes() throws Exception {
        String paragraph="La lecture peut être définie comme une activité qui vise à donner un sens à des signes graphiques et à des mots.";
        String page="<main><ul><li>Afrikaans</li></ul><div class='mw-parser-output'>"
                +"<div class='hatnote'><p>Homonymes</p></div><p>"+paragraph+"<sup class='reference'>[1]</sup></p>"
                +"<h2>Notes et références</h2><ul><li>Source</li></ul></div></main>";
        assertEquals(paragraph,WebArticle.extract(Jsoup.parse(page)).trim());
    }
}
