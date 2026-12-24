package org.scalanative.testsuite.javalib.math

import java.math.BigInteger

import org.junit.Assert._
import org.junit.Test

/* Multi-word arithmetic against values computed independently (Python
 * integers), covering the schoolbook multiplication, squaring, Knuth division
 * and Montgomery / even-modulus modPow paths.
 */
class BigIntegerLargeValuesTest {
  import BigIntegerLargeValuesTest._

  @Test def multiply(): Unit = {
    assertEquals(p512, a512.multiply(b512))
    assertEquals(p512, b512.multiply(a512))
    assertEquals(p1024, a1024.multiply(b1024))
    assertEquals(pNeg, a1024.negate().multiply(b1024))
    assertEquals(pNeg, a1024.multiply(b1024.negate()))
    assertEquals(p1024, a1024.negate().multiply(b1024.negate()))
    assertEquals(p2048, a2048.multiply(b2048))
  }

  @Test def square(): Unit = {
    assertEquals(sq512, a512.multiply(a512))
    assertEquals(sq2048, a2048.multiply(a2048))
    assertEquals(sq2048, a2048.pow(2))
    assertEquals(pow7, a512.pow(7))
  }

  @Test def divideAndRemainder(): Unit = {
    assertEquals(quot, num.divide(den))
    assertEquals(rem, num.remainder(den))
    val qr = num.divideAndRemainder(den)
    assertEquals(quot, qr(0))
    assertEquals(rem, qr(1))
    assertEquals(quotNeg, num.negate().divide(den))
    assertEquals(remNeg, num.negate().remainder(den))
    assertEquals(num, quot.multiply(den).add(rem))
    assertEquals(b2048, p2048.divide(a2048))
    assertEquals(BigInteger.ZERO, p2048.remainder(b2048))
  }

  @Test def modPow(): Unit = {
    assertEquals(modPowOdd, base.modPow(exp, m1024))
    assertEquals(modPowEven, base.modPow(exp, mEven))
    assertEquals(modInv, base.modInverse(m1024))
    assertEquals(BigInteger.ONE, base.multiply(modInv).mod(m1024))
  }

  @Test def byteArrayAndStringRoundTrips(): Unit = {
    for (x <- Seq(a512, b1024, p2048, pNeg, pNeg.subtract(BigInteger.ONE))) {
      assertEquals(x, new BigInteger(x.toByteArray()))
      assertEquals(x, new BigInteger(x.toString()))
      assertEquals(x, new BigInteger(x.toString(16), 16))
      assertEquals(x, new BigInteger(x.toString(7), 7))
    }
    for (len <- 1 to 9) {
      val bytes = Array.tabulate[Byte](len)(i => (0x81 + 13 * i).toByte)
      val pos = new BigInteger(1, bytes)
      assertEquals(len, (pos.bitLength() + 7) / 8)
      assertEquals(pos, new BigInteger(pos.toByteArray()))
      val neg = new BigInteger(bytes)
      assertTrue(neg.signum() < 0)
      assertEquals(pos.subtract(BigInteger.ONE.shiftLeft(8 * len)), neg)
    }
  }
}

object BigIntegerLargeValuesTest {
  private def big(hex: String): BigInteger = new BigInteger(hex, 16)

  private val a512 = big(
    "e3a06de2f6bcdf1d51dedd1b26e92751ad7ec19aaba36c719a94e81d658a0479" +
      "7c2e344af87c60ceb05341318217a5d693cf841345d2801be4a302195cd22011"
  )
  private val b512 = big(
    "88ceb5ad8914f37835475049a74882280e31c3b98d5f56ffd44915eee521f56a" +
      "741083480c92e56b124f584c908e7fb5e77a2ba25de242e15ff7ab7a40f0fc1d"
  )
  private val a1024 = big(
    "d81bff493af4ae84e2b1c06d7b31213958151bac37c4cf3191f1a40122ae06e9" +
      "3d1107cf4ec2fe79a86941d2e564070d0aadddb1e551121f7b5304892e3505e2" +
      "8a6a071228ad73bf374b9950a66880fc05e01a66946eaed00a9b16811bfeb5ba" +
      "de5e818266bc3286d1567b20537d031c206d78ade670b21c0c05eaa8921480ee"
  )
  private val b1024 = big(
    "cd26536e8d4bbc15802c9d0816ccbb6289f2dd50cdd766a6b3771a7f0c6351f4" +
      "a1a78873f1564cf55061990ba3280b076ad809a272e35cfbc7ff63ae149d446b" +
      "773fa1cc556ea21aa16c49cdbf1c7f99655efa301a812542d61d1cd04ddd2fcc" +
      "d073c15e760fb05a14c2d783bc796fac67313e17aa24da5dc33e67c716"
  )
  private val a2048 = big(
    "a86be461d2e9a8f88ca63e69af43a2bfa6b34827d630d8e821782d7036920263" +
      "70477313697311c4bbfdbdc242229cadc5b901ddf5134c5eb2db4b8b8b90abcb" +
      "8184abedd4368d8bd53243a9a0c019f491eb8179c8df2d6a1317387e2c04c4ec" +
      "cfdfd22465064d63002cdce41a7732d55615e971f458cbdb55ac6fe30c1ea6b7" +
      "5e27223b76fc0da07930d08db0b82991beceb6be650e56124827796fd9102ed4" +
      "5beaed4651bf34fbe8cdaa2fe7bdb27bfc11f5264bde4d109d9caf70a090c758" +
      "b0a5d142dc24318ca0b916c776ad83129ccbdefead040b90ec225ac0635c0b6e" +
      "64c5364fef8fa09ec869558775e65d00345507b7febc2bf404d275dd55eb57df"
  )
  private val b2048 = big(
    "d5c41fb71d7c3cddad8aa166ef51fc73dd2d46269e93b569b05d876be4522403" +
      "e159dd103a27b3ae7c499cea7e23bb28b2d06eec7cae06fee1ac8ec672707a04" +
      "ba0a0d0643e0d11925f94ff9fcde9633e0ed89bf37c2fe9537c6ad24a7fa555b" +
      "e0fb8b16e9a7a27961ef173676159e5d6157c766c3aabc2287c27e6389102f37" +
      "34d0e22a4a87e239f703e282bd6533a134b93e89e0e796b303e6298308eb547c" +
      "114bf3e465af4e4149121f719fbb8828fb5c97241692207f8bc845f89e8bf552"
  )
  private val m1024 = big(
    "d86ffb0494558ccb5ce9bfaa14fc26428b268c0b045d0ec99d40261c5769a151" +
      "5168f4bf0146241bb88b7341329f3213bc0dce586619431bf237d081c83ac504" +
      "1fe9e0210c8d3e4637e7d85fc6336a3dc3e30f65c828b521bc705a0000906f58" +
      "1282a682f05413a3e33feb82513059eebc45c3848e6fdd72004d1e4a0cc3bb2d"
  )
  private val mEven = big(
    "9e95430ee4f70d211a222224f9ae17de3cbba49f06439b7c5269b2e761570f03" +
      "aae0b5f4b51929e51c6c573d00191afa74696c011c5a525bf97510ba3a911516" +
      "1b0551c261f645fc5ac392efe4c3a56f68e35447d85cfca"
  )
  private val base = big(
    "b2ae9c39e7c3c475e9f9b7c8a0e3b417c28fda41a61941141e7bceca5cbc46f9" +
      "c8ab32ffa7cad362da076d6e680f438eab9570d38750f57de9232c7a7afe0b7b" +
      "798fecddf870306c52b047a4ea86438d4ed391d2310dd559e8fd761440aea176" +
      "c3aa194fe294efa0e9c96ace53f37dc453b9c18550eb840ecb727b1cf4"
  )
  private val exp = big(
    "c2300e49772a8f39eff197cf78b2ed2777ae40f6d1aaae1bcae800e3eec91016" +
      "2224b61b759696462ad4c71372a8b1e3deecd6a5066d7665e1c4e7429b3b3d87" +
      "b15625025713311acb5e039f1c2fd9559dc68f0b58821d8f26120a2b29114e05" +
      "8b871fb5a130773515612db2e707331a4dee5bd7a58d6007d7d104f529b8ca80"
  )
  private val num = big(
    "c700bf90995c73c47f7994596acd34533678cd49ded52a8085232b8fe7c48d7a" +
      "28532215fe441e35b4b0cdf19a44c16c8e6623038ba2746440621aa5622cbd43" +
      "f0854c26d920499d1bf4b44d136a529b326e88b37c8d8bc0bd46cd032fac81e7" +
      "9bee085fa52f78845bad5cfa0bb8d8e72d77e38924e4dd06b093974383632775" +
      "4c051128424e45a3b313a253e2beb9081476e94bca961d26bb53d8fbb281c064" +
      "cd4175e89e46da2ea9941a4ef7fc53918182f3b84ec5a6369b84c505a80608d0" +
      "b573f27d6fbb5a5bbbe7097a4915f2f705805652e7428fb20b47c4265a4685bd" +
      "959590dab74f2706977f59fcb3f0d21502c1fe9b18fc35f3bd3a73303c5520a7"
  )
  private val den = big(
    "d6ce7b153fbafce9ad931815f3b2b2f621b60d510a0679b5c9e006103fe0e71b" +
      "66040939932e5e24c7e91668fdd42721f44f05f98097017048045b3b4fdee101" +
      "515afa1586ff13a9ca0c51acf428351d5fbaa74a1e39cb3"
  )
  private val p512 = big(
    "79a50703bab6192a9b20b4e264bcca7e477d2e57120136fbf75e91e35fea538d" +
      "bfac43d4c4f0654ee48f87bc094f4c75acd0d03889a38d1d1a63f4164eec0fea" +
      "9f4bf1a92877788f6970c377382cf28b8159e256b503bc3346d852b45b906b22" +
      "1720f4bb2d00434974d70e15cea424b33111997cb7381c3c8279645aab4e5ded"
  )
  private val sq512 = big(
    "ca65e76a0c726f1a4d200253ad964a82197811a1b7ce7830a8857fa92d64aed8" +
      "41df37e50bdb9db82d0b54044ed67e8cb94ef674324efe3e58438b11f5c6e3c0" +
      "07e0ab44f970cde23435676fe961d5e3e2f2f28c7de1a8d2501e5bb1ac1260ab" +
      "b7f4735ff0047854a5e514fb1aca4cca00146a4053eea83fa8d83ad6d7e84121"
  )
  private val p1024 = big(
    "ad2ec603f0287a3cd0e07b339b70a08438af3391cf2f7ec64f94a232e290a3ad" +
      "d2934d17964f43e4eb1ebbee0702d6308be385a054c1d32da4c355cc868a9a9c" +
      "0090ccc14daca090bf8b28beefcea418a7e6baf0c34dc941e6edf62f874d6c17" +
      "3235f1c494e354898371625512693824ac8bb481194ccbb5e81c6c7ab0249b8f" +
      "4de9baab0ac1cc6e25dc8a7cca2a5f702771426c3e121179bad4c819891c6b32" +
      "0c8c21c695fa5330d83aead04f7fe1d606fae0cb57398bebb4e94640ec9c0ce6" +
      "71e80e14cdd13cc8a34f648adaa0da453d1806cad710583c88e549eb57153bd0" +
      "bf3d3a463ee11a62996813e2b932fb8bca5404a413da3f9cce01be1674"
  )
  private val pNeg = big(
    "-ad2ec603f0287a3cd0e07b339b70a08438af3391cf2f7ec64f94a232e290a3a" +
      "dd2934d17964f43e4eb1ebbee0702d6308be385a054c1d32da4c355cc868a9a9" +
      "c0090ccc14daca090bf8b28beefcea418a7e6baf0c34dc941e6edf62f874d6c1" +
      "73235f1c494e354898371625512693824ac8bb481194ccbb5e81c6c7ab0249b8" +
      "f4de9baab0ac1cc6e25dc8a7cca2a5f702771426c3e121179bad4c819891c6b3" +
      "20c8c21c695fa5330d83aead04f7fe1d606fae0cb57398bebb4e94640ec9c0ce" +
      "671e80e14cdd13cc8a34f648adaa0da453d1806cad710583c88e549eb57153bd" +
      "0bf3d3a463ee11a62996813e2b932fb8bca5404a413da3f9cce01be1674"
  )
  private val p2048 = big(
    "8ca2cc7dc88ff42110edb8cd071bbd4d2fba0bcb621181f6498be709d8982e26" +
      "c7cbcc10e5497d88cd9fefd2e146495b0801d52025bc2e401c515cc250f785dd" +
      "3fe49a5840dec9d1251d4272dfcfcf0cf0ceac8c9fff26bad8ed95cd8aa665ae" +
      "de9b12ed45562db36bdd37a8a2527775a4263435c9627f5e75130eec5fc9a71d" +
      "4fee0eb2a595d066521301a36cf6d37d1e5318e6421ad5475e7019d410a7d9b8" +
      "909d16ad038e438c07af9f0e9d348938e5c6e30438c52122cea8ab89d9ff35fd" +
      "cc83e6e2e1849865b87aef6438b04eec97aae2f32ccaa752fa723da74749851b" +
      "90c9a6082f4ca29bb5a82546aea0ae575affc867774310968220b72a17e96054" +
      "5e3fd2d7d6b566010dbdf43dfaa7adceed7ea66bb65bdb7367ebe3684655b3d5" +
      "9c9bb7ea3add98b21c32e47fec11fcde9c2a307d3e12f85cbc66d880162897d8" +
      "5aeb64c0287958129765d1fb00a1205dded0ec63bd457694f3a0e2d60ba39a14" +
      "f7c60a1c1b604c91e6aebc18735d4fb5db33eeb7e834522765d6ae6536be08f3" +
      "77e6d83d3aa17665b3b9d3db11448a0321ab9c09db04029589c7bd6c25cd777c" +
      "4b7ba4f55caebdb81b3ea158a9643a0e46f6a8cf20f25692f64fb62c188f906e"
  )
  private val sq2048 = big(
    "6ecdc9391a57622b3030ba426240c35ae35d41e3e5cbe254fe85d87ad3dfc463" +
      "3389f8d2334e6573fcdc2cee1a449bc299eaff319212127a1006fb2b3317738b" +
      "42222278fca95dadf4dbe30fa33502411c95c4c6273fc3250fef5e1b4b0866e5" +
      "5da741a7959431870fbc21db269183c5a274eeb972cdcf8dd68e27b57d9cea8c" +
      "0559c5705a0115a992839f21b279885f40d4a25741dac8d41fd472b64f83a525" +
      "a86dcaaeb27560ad20188ac114ad557d209c125a3f4cac1bae734821d4d8ef3d" +
      "4a3a159f25ea4ddc7617a95f5c54d2ef0564267071396c586e2baee783034347" +
      "934c052777ffb4a60bdaadcc942f2a95598e9566e1b819ac62e8ac1a0c7c741c" +
      "8a468d18ae0f9730fdf12ef05ebec66b10bd1d063392da60803683fd955341d3" +
      "f4281d51e32334abceca33c67f6e191e0ba2b0e71365f81aed715d332cef1009" +
      "760ff4c779b371595070d4f58a04d2e43f584d61dd352e06318c7974553a6663" +
      "15a819cb2f7adf113e1ebf41cf230ffe6ea3d21db5d3531a882e7bc3eb62ba9c" +
      "3e0115577c2a6e94a56fdf15ba1c03ce4a821fdde3d37f0abcc1c0214dcc608b" +
      "98fd57a57169198a4bfbf45f428c6adc049de85b8fab8ef99be6b15e8d0ebe2f" +
      "10492107a60e0cb4422d36f713fc2189accd60958a0bcaaa155474c1140ebde8" +
      "9579275dc63e3a833a49e9221f49e656dfd15056ebc0cbd9b559adba87935441"
  )
  private val pow7 = big(
    "707dff2cac39e65f31a5238c4841d460fd464cc61fdba64b65972bf82109b5d9" +
      "e030b42b68a7597e2c7db8254a941f69d933d8dd1d02a22b70c71bbbd7233b74" +
      "bf54bb491345cb18b0cafdcfd3c3a239490ed8ae5dee539ecf8418f66e24eb60" +
      "e7f8790bfdd87f421a4b50d170b9421b320a92cb6d131e1fed7ad488b56966cd" +
      "09770bcbddb6da850622e256fe0e57384fe42a748123c6547de47fd696362871" +
      "5614a750afad4594be96abafd766f582231dc47f3d8fda5b5dfab947f0ba8d19" +
      "a6e9fb6296c640651b2cf809786ea954f359fc5ba2a6df70e51ae16ce1373c4d" +
      "b853bf4bd92d594af0b18637c4675197811e2db3956b762b2d8860642c4b5c1f" +
      "ceb8d6b71cc4b131e91fc82e86d475d7931954ab9a387661a11e7dea1aaba9f0" +
      "5f3506a65d9719969120dcdab41bd3175c54d8d9ea64a1f0bb00601244639897" +
      "e39ef06c43bb5ff65368055b4868afc4e577b72bc03f318c8b66c1ca310aa743" +
      "37d826a9fce04c18a4ce803e449db7b6f631fd5ee11b8d811ca5456a414657e0" +
      "f644fd8dd0245dc5fd3046c45dbff61f0e91a210191db76409045fc4a72541b4" +
      "9c0404be29da2355b83a01568b9ea42de56a75c36d79d7dae26e9b3644e82571"
  )
  private val modPowOdd = big(
    "522a3e5aeb4a44ac8670768198d17981b2cec9cb92fffdb7ec571303dbbd6811" +
      "3ce152f38a776afbaecf2f873f15e87957d77c7ddd1b798517b49dd8d4d125ba" +
      "75c45dee051dba869dfc1bcfd0db2b27944f3966432897c97bda9e41a628b7d4" +
      "e4f7a3bac0f1bdb0d2daf55c0b1724a93c3daed21ea649947f556bf9475474f4"
  )
  private val modPowEven = big(
    "2ab5e9b99aca0862f71b25a40410308cb2d731f80ae4844e452307832a03bc78" +
      "fc538fc5a2aefb7a96e3b5c88d0e9dc4217c0a64eab239379ceaf0b5a48cf49a" +
      "ba78e11a29065189024d75586e44fa79e58e2a0a28abef2"
  )
  private val modInv = big(
    "81f11bdcd90f45c8e77baaa8a6209c61afa149683b4f1a87ab00aafecec9bc72" +
      "5447e6776c65d9ca55397a38a1b9079f402bcef64f82b0e08322168bf167b477" +
      "935db6721ce46f1837b0f8945d2ba069293880d7ad21b3899e37269b07082f51" +
      "2b1ae58c6efc6d444ab489adc181016178d5d7b48d5c0d117b661abc3122dc24"
  )
  private val quot = big(
    "ed2a6af367952f4d0dba59b8162a04391da7a6cf9a35a57ab3c3b5caad96408c" +
      "3ed873bad7ac0a03eb9383400f619624db8e814922ed51c4f053279f7bdbfcef" +
      "8a6cb2d72a832530aabcbf003dfa4ef0ebc4d2d577b02b580dc8d4f235d53899" +
      "1b45f0cd27294e16bbbb2984079481dae79d6b1aedbe89072e732180cce926b4" +
      "e7fb7f20dd91784bbb7979e4cb5241e5605f0f8ec4a82fd474aa843a8ac22ec0" +
      "803e32ce7cae8b1a0"
  )
  private val rem = big(
    "2f44a0b9c0207b305beb6cb09476c8f8f4cdfe8c3c7f9dd3f5097a8162ebe7f0" +
      "2382bf66318e79003e4ade6e8a13bbd18528fb878fc189bcaa19e7484296aa84" +
      "862c530de90dd9b3f62bf022b9010f53e9accec6e836dc7"
  )
  private val quotNeg = big(
    "-ed2a6af367952f4d0dba59b8162a04391da7a6cf9a35a57ab3c3b5caad96408" +
      "c3ed873bad7ac0a03eb9383400f619624db8e814922ed51c4f053279f7bdbfce" +
      "f8a6cb2d72a832530aabcbf003dfa4ef0ebc4d2d577b02b580dc8d4f235d5389" +
      "91b45f0cd27294e16bbbb2984079481dae79d6b1aedbe89072e732180cce926b" +
      "4e7fb7f20dd91784bbb7979e4cb5241e5605f0f8ec4a82fd474aa843a8ac22ec" +
      "0803e32ce7cae8b1a0"
  )
  private val remNeg = big(
    "-2f44a0b9c0207b305beb6cb09476c8f8f4cdfe8c3c7f9dd3f5097a8162ebe7f" +
      "02382bf66318e79003e4ade6e8a13bbd18528fb878fc189bcaa19e7484296aa8" +
      "4862c530de90dd9b3f62bf022b9010f53e9accec6e836dc7"
  )
}
