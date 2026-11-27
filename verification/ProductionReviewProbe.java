import net.ezpay.bank.*;
import net.ezpay.config.*;
import net.ezpay.hooks.CoinsEngineHook;
import net.ezpay.providers.bank.*;
import net.ezpay.utils.FormatUtils;
import org.bukkit.configuration.file.YamlConfiguration;
import org.json.JSONObject;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

// Executes production JAR methods; Unsafe is only used to bypass Bukkit-owned constructors.
public class ProductionReviewProbe {
  public static class TestPlugin extends org.bukkit.plugin.java.JavaPlugin {
    @Override public Logger getLogger(){return Logger.getLogger("test");}
  }
  static int post(int port,String body,String key)throws Exception {
    var req=java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/test"));
    if(key!=null)req.header("Authorization",key);
    return java.net.http.HttpClient.newHttpClient().send(req.POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build(),java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode();
  }
  public record Result(boolean success) {}
  static sun.misc.Unsafe unsafe;
  static int passed, failed;
  static { try { var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); unsafe=(sun.misc.Unsafe)f.get(null); } catch(Exception e){throw new RuntimeException(e);} }
  static void set(Object obj,String name,Object value)throws Exception {var f=obj.getClass().getDeclaredField(name); f.setAccessible(true); f.set(obj,value);}
  static void check(String name,boolean ok){System.out.println((ok?"PASS ":"FAIL ")+name);if(ok)passed++;else failed++;}
  static void databaseChecks()throws Exception {
    var hc=new com.zaxxer.hikari.HikariConfig();hc.setJdbcUrl("jdbc:h2:mem:regression;MODE=MySQL;DB_CLOSE_DELAY=-1");
    try(var ds=new com.zaxxer.hikari.HikariDataSource(hc)) {
      try(var c=ds.getConnection()) {
        for(var name:new String[]{"0001_init.sql","0002_discord_integration.sql","0003_payer_uuid.sql","0004_security_indexes.sql","0005_unique_transaction_keys.sql","0006_unicode_player_names.sql"}) {
          try(var in=ProductionReviewProbe.class.getClassLoader().getResourceAsStream("db/migrations/h2/"+name)) {
            for(var sql:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())try(var st=c.createStatement()){st.execute(sql);}
          }
        }
      }
      var db=(net.ezpay.database.DatabaseManager)unsafe.allocateInstance(net.ezpay.database.DatabaseManager.class);set(db,"dataSource",ds);
      var dao=new net.ezpay.database.BankLogDAO(db);
      var uuid=java.util.UUID.randomUUID();
      long id=dao.insertPending(uuid,"Test",50000,"TEST123","payos",System.currentTimeMillis()-1000,"MINECRAFT",null,null,null,null,null);
      dao.markStatus(id,"EXPIRED");
      check("DB accept-late false excludes expired",dao.getPendingAll(false).isEmpty());
      check("DB accept-late true includes expired",dao.getPendingAll(true).size()==1);
      check("DB claim expired order",dao.claimForCredit(id,"payos-test",50000));
      check("DB duplicate claim rejected",!dao.claimForCredit(id,"payos-test",50000));
      check("DB claimed txId detected",dao.bankTxExists("payos-test"));
      dao.releaseCreditClaim(id);
      check("DB failed credit released",dao.findById(id).getStatus().equals("PENDING")&&!dao.bankTxExists("payos-test"));
      dao.claimForCredit(id,"payos-test",50000);
      try(var c=ds.getConnection()){c.setAutoCommit(false);check("DB markSuccess",dao.markSuccess(c,id,"payos-test",50,50000));c.commit();}
      check("DB settled order excluded and txId retained",dao.getPendingAll(true).isEmpty()&&dao.bankTxExists("payos-test")); dao.recordAmountMismatch(id, 1000); check("RACE preserve received amount after SUCCESS", dao.findById(id).getReceivedAmount() == 50000); dao.markStatus(id,"EXPIRED"); check("RACE stale expiry must preserve SUCCESS", dao.findById(id).getStatus().equals("SUCCESS"));
    }
  }
  public static class SlowEconomy {
    public final java.util.concurrent.CompletableFuture<Result> pending = new java.util.concurrent.CompletableFuture<>();
    public java.util.concurrent.CompletableFuture<Result> depositAsync(java.util.UUID uuid, String currency, double amount) { return pending; }
  }
  static void timeoutCheck() throws Exception {
    var serverField = org.bukkit.Bukkit.class.getDeclaredField("server"); serverField.setAccessible(true);
    var old = serverField.get(null);
    var server = java.lang.reflect.Proxy.newProxyInstance(org.bukkit.Server.class.getClassLoader(), new Class<?>[]{org.bukkit.Server.class}, (p,m,a) -> m.getName().equals("getLogger") ? Logger.getLogger("probe") : null);
    serverField.set(null, server);
    try {
      var hook = (CoinsEngineHook) unsafe.allocateInstance(CoinsEngineHook.class);
      var api = new SlowEconomy(); set(hook,"excellentApi",api); set(hook,"currencyId","coins");
      var method = CoinsEngineHook.class.getDeclaredMethod("excellentDeposit",java.util.UUID.class,double.class); method.setAccessible(true);
      boolean returned = (boolean)method.invoke(hook,java.util.UUID.randomUUID(),50d);
      boolean stillRunning = !api.pending.isDone();
      api.pending.complete(new Result(true));
      check("TIMEOUT must not report retryable failure while deposit can succeed", !(!returned && stillRunning && api.pending.join().success()));
    } finally { serverField.set(null,old); }
  }
  public static void main(String[] args)throws Exception {
    timeoutCheck();
    var hook=(CoinsEngineHook)unsafe.allocateInstance(CoinsEngineHook.class);
    var success=CoinsEngineHook.class.getDeclaredMethod("isOperationSuccess",Object.class);success.setAccessible(true);
    try {
      var actual=Class.forName("su.nightexpress.excellenteconomy.api.currency.operation.OperationResult");
      check("actual EE 2.8 SUCCESS",(boolean)success.invoke(hook,actual.getField("SUCCESS").get(null)));
      check("actual EE 2.8 FAILURE",!(boolean)success.invoke(hook,actual.getField("FAILURE").get(null)));
    } catch (UnsupportedClassVersionError e) { System.out.println("BLOCKED actual ExcellentEconomy runtime: "+e.getMessage()); }
    check("success method true fixture",(boolean)success.invoke(hook,new Result(true)));
    check("success method false fixture",!(boolean)success.invoke(hook,new Result(false)));
    check("null economy result",!(boolean)success.invoke(hook,new Object[]{null}));
    var wh=WebhookServer.Companion;
    check("SePay outgoing ignored",wh.parseWebhookResult("{\"transferType\":\"out\",\"id\":1,\"transferAmount\":50000}") instanceof WebhookServer.WebhookParseResult.Ignored);
    check("SePay null id ignored",wh.parseWebhook("{\"transferType\":\"in\",\"id\":null,\"transferAmount\":50000}")==null);
    check("SePay decimal amount",wh.parseWebhook("{\"transferType\":\"in\",\"id\":1,\"transferAmount\":50000.00}").getAmount()==50000);
    check("malformed rejected",wh.parseWebhookResult("{") instanceof WebhookServer.WebhookParseResult.Invalid);
    String data="{\"amount\":50000,\"description\":null,\"orderCode\":123}";
    String sig=FormatUtils.INSTANCE.hmacSha256Hex("test-secret","amount=50000&description=&orderCode=123");
    String body="{\"data\":"+data+",\"signature\":\""+sig+"\"}";
    check("PayOS valid HMAC/null",wh.verifyPayOSSignature(body,"test-secret"));
    check("PayOS tamper rejected",!wh.verifyPayOSSignature(body.replace("50000","60000"),"test-secret"));
    check("SePay header",wh.isHeaderAuthorized("Apikey test-secret","test-secret"));
    check("SePay polling decimal/null/out",SePayBP.Companion.parse("{\"transactions\":[{\"id\":1,\"amount_in\":\"50000.00\",\"transaction_content\":null},{\"id\":null,\"amount_in\":50000},{\"id\":2,\"amount_in\":0}]}",null).size()==1);
    check("Web2M incoming/outgoing",Web2MBP.Companion.parse("{\"status\":true,\"transactions\":[{\"id\":1,\"amount\":50000,\"type\":\"OUT\"},{\"id\":2,\"amount\":\"50000.00\",\"type\":\"IN\"}]}",null).size()==1);
    var response=new AtomicReference<String>();
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    server.createContext("/",ex->{ex.getRequestBody().readAllBytes();byte[] bytes=response.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);ex.sendResponseHeaders(200,bytes.length);ex.getResponseBody().write(bytes);ex.close();});server.start();
    try {
      var cfg=(ProviderConfig)unsafe.allocateInstance(ProviderConfig.class);var yaml=new YamlConfiguration();
      yaml.set("api-url","http://127.0.0.1:"+server.getAddress().getPort());yaml.set("client-id","test");yaml.set("api-key","test");yaml.set("checksum-key","test");set(cfg,"config",yaml);
      var provider=new PayOSBP(cfg,Logger.getLogger("test"));
      response.set("{\"code\":\"00\",\"data\":{\"bin\":\"970422\",\"accountNumber\":\"123456\",\"accountName\":\"TEST\",\"description\":\"PAYOS123\",\"checkoutUrl\":\"https://example.test/pay\"}}");
      var order=provider.createTransaction("EZPAY123",50000);
      check("PayOS uses returned details",order.getAccountNumber().equals("123456")&&order.getContent().equals("PAYOS123")&&order.getCheckoutUrl()!=null);
      var main=(MainConfig)unsafe.allocateInstance(MainConfig.class);
      check("QR uses PayOS details",QRCodeUtil.INSTANCE.buildUrl(main,50000,"EZPAY123",order).contains("970422-123456-qr_only.png?amount=50000&addInfo=PAYOS123"));
      response.set("{\"code\":\"00\",\"data\":{\"status\":\"PAID\",\"amountPaid\":50000}}");
      check("paid remains watched before commit",provider.fetchIncoming().size()==1&&provider.fetchIncoming().size()==1);
      provider.unwatch("EZPAY123");check("unwatch after commit",provider.fetchIncoming().isEmpty());
      var restored=new PayOSBP(cfg,Logger.getLogger("test"));restored.watch("EZPAY123");
      var details = restored.orderDetails("EZPAY123"); check("RESTORE actual QR fields present", details != null && details.getBankCode() != null && details.getAccountNumber() != null && details.getContent() != null && details.getCheckoutUrl() != null);
      response.set("{\"code\":\"99\",\"desc\":\"test failure\"}");boolean threw=false;try{provider.createTransaction("FAIL123",50000);}catch(IllegalStateException e){threw=true;}check("provider error throws",threw);
      response.set("{\"code\":\"00\",\"data\":null}");threw=false;try{provider.createTransaction("EMPTY123",50000);}catch(IllegalStateException e){threw=true;}check("missing PayOS data rejected",threw);
      check("decimal three zero places preserved",wh.parseWebhook("{\"transferType\":\"in\",\"id\":3,\"transferAmount\":50000.000}").getAmount()==50000);
      var plugin=(TestPlugin)unsafe.allocateInstance(TestPlugin.class);
      set(main,"bankProvider","sepay");set(main,"webhookPort",0);set(main,"webhookPath","/test");yaml.set("webhook-api-key","test-key");
      var webhook=new WebhookServer(plugin,main,cfg,(BankManager)unsafe.allocateInstance(BankManager.class));
      var sf=WebhookServer.class.getDeclaredField("server");sf.setAccessible(true);
      webhook.start();
      int port=((HttpServer)sf.get(webhook)).getAddress().getPort();
      try {
        check("HTTP outgoing returns 200",post(port,"{\"transferType\":\"out\"}","Apikey test-key")==200);
        check("HTTP unauthorized returns 401",post(port,"{\"transferType\":\"out\"}",null)==401);
      }finally{webhook.stop();}
      set(main,"bankProvider","payos");yaml.set("checksum-key","test-secret");yaml.set("webhook-api-key","");
      set(main,"webhookPort",port);webhook.start();
      try {
        check("HTTP restart same port/HMAC without header",post(port,body.replace("{\"data\":","{\"success\":false,\"data\":"),null)==200);
        check("HTTP invalid HMAC returns 401",post(port,body.replace("50000","60000"),null)==401);
      }finally{webhook.stop();}
    } finally {server.stop(0);}
    databaseChecks();
    System.out.println("RESULT passed="+passed+" failed="+failed);
    if(failed>0)System.exit(1);
  }
}
