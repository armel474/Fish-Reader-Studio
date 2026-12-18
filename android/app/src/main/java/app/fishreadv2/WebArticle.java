package app.fishreadv2;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import okhttp3.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

final class WebArticle {
    private static final Pattern LINK=Pattern.compile("(?i)https?://[^\\s<>]+");
    static String link(String text){
        Matcher m=LINK.matcher(text);
        if(!m.find()) return null;
        String first=m.group().replaceAll("[.,;!]+$","");
        return m.find()?null:first;
    }

    static boolean publicAddress(InetAddress address){
        if(address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] b=address.getAddress();
        int first=b[0]&255, second=b[1]&255;
        if(b.length==16) return (first&224)==32 && !(first==32 && second==2);
        return first!=0 && first<224 && !(first==100 && second>=64 && second<=127)
                && !(first==198 && (second==18 || second==19));
    }

    static HttpUrl target(String url) throws IOException {
        HttpUrl h=HttpUrl.parse(url);
        if(h==null || !h.isHttps() || h.port()!=443 || !h.username().isEmpty() || !h.password().isEmpty()
                || !h.host().contains(".") || h.host().endsWith(".local")) throw new IOException("Lien HTTPS public requis");
        return h;
    }

    // Resolve and validate the actual addresses the connection will use, including redirects.
    static Book fetch(File root,String link) throws IOException {
        OkHttpClient client=new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .callTimeout(25,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
                .dns(host->{
                    List<InetAddress> addresses=Dns.SYSTEM.lookup(host);
                    for(InetAddress a:addresses) if(!publicAddress(a)) throw new UnknownHostException();
                    return addresses;
                }).build();
        HttpUrl url=target(link);
        for(int i=0;i<5;i++){
            if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            Request request=new Request.Builder().url(url).header("Accept","text/html")
                    .header("User-Agent","VesprVox/1.16 Android").build();
            try(Response response=client.newCall(request).execute()){
                if(response.isRedirect()){
                    String location=response.header("Location");
                    HttpUrl next=location==null?null:url.resolve(location);
                    if(next==null || !next.host().replaceFirst("^www\\.","").equals(url.host().replaceFirst("^www\\.","")))
                        throw new IOException("Domaine différent");
                    url=target(next.toString());
                    continue;
                }
                ResponseBody body=response.body();
                if(!response.isSuccessful() || body==null || !response.header("Content-Type","").toLowerCase(Locale.ROOT).contains("text/html"))
                    throw new IOException("Article indisponible");
                if(!body.source().request(4L*1024*1024)){
                    Document html=Jsoup.parse(body.byteStream(),null,url.toString());
                    String text=extract(html);
                    Element h=html.selectFirst("h1");
                    String title=h==null?html.title():h.text();
                    return Book.save(root,title.isEmpty()?url.host():title,text);
                }
                throw new IOException("Page trop volumineuse");
            }
        }
        throw new IOException("Redirections");
    }

    static String extract(Document doc) throws IOException {
        doc.select("script,style,noscript,iframe,form,nav,footer,aside,button,svg,[hidden],[aria-hidden=true],.comments,.related,.advertisement,[role=navigation],[role=menu],[role=listbox],[role=menubar],.toc,.table-of-contents").remove();
        Element main=doc.selectFirst(".mw-parser-output");
        boolean wiki=main!=null;
        if(wiki){
            main.select(".metadata,.hatnote,.reference,.references,.mw-editsection,.navbox,.infobox,.bandeau-portail,.noprint").remove();
        }else{
            main=doc.selectFirst("[itemprop=articleBody]");
            if(main==null) main=doc.selectFirst("article");
        }
        if(main==null) main=doc.selectFirst("main,[role=main]");
        if(main==null) main=doc.body();
        StringBuilder text=new StringBuilder();
        for(Element el:main.select("h2,h3,h4,p,li,blockquote,pre")){
            if(el.select("p,li,blockquote,pre").size()>(el.is("p,li,blockquote,pre")?1:0)) continue;
            String line=el.text().trim();
            if(wiki && el.is("h2") && line.matches("(?iu)(notes( et références)?|références|voir aussi|bibliographie|liens externes|references|see also|external links)")) break;
            if(!line.isEmpty()) text.append(line).append("\n\n");
        }
        if(text.length()<100) throw new IOException("Article incomplet");
        return text.toString();
    }
}
