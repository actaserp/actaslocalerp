package mes.domain.entity.commute;

import lombok.*;

import javax.persistence.*;
import java.math.BigDecimal;

@Setter
@Getter
@Entity
@NoArgsConstructor
@Table(name = "tb_pb201")
public class TB_PB201 {

    @EmbeddedId
    private TB_PB201_PK id;

    @Column(name = "worknum")
    private Integer worknum;

    @Column(name = "holiyn", length = 1)
    private String holiyn;

    @Column(name = "workyn", length = 1)
    private String workyn;

    @Column(name = "workcd", length = 2)
    private String workcd;

    @Column(name = "starttime", length = 5)
    private String starttime;

    @Column(name = "endtime", length = 5)
    private String endtime;

    @Column(name = "worktime", precision = 5, scale = 2)
    private BigDecimal worktime;

    @Column(name = "nomaltime", precision = 5, scale = 2)
    private BigDecimal nomaltime;

    @Column(name = "overtime", precision = 5, scale = 2)
    private BigDecimal overtime;

    @Column(name = "nighttime", precision = 5, scale = 2)
    private BigDecimal nighttime;

    @Column(name = "holitime", precision = 5, scale = 2)
    private BigDecimal holitime;

    @Column(name = "jitime")
    private int jitime;

    @Column(name = "jotime")
    private int jotime;

    @Column(name = "yuntime")
    private int yuntime;

    @Column(name = "abtime")
    private int abtime;

    @Column(name = "bantime")
    private int bantime;

    @Column(name = "adttime01", precision = 5, scale = 2)
    private BigDecimal adttime01;

    @Column(name = "adttime02", precision = 5, scale = 2)
    private BigDecimal adttime02;

    @Column(name = "adttime03", precision = 5, scale = 2)
    private BigDecimal adttime03;

    @Column(name = "adttime04", precision = 5, scale = 2)
    private BigDecimal adttime04;

    @Column(name = "adttime05", precision = 5, scale = 2)
    private BigDecimal adttime05;

    @Column(name = "adttime06", precision = 5, scale = 2)
    private BigDecimal adttime06;

    @Column(name = "adttime07", precision = 5, scale = 2)
    private BigDecimal adttime07;

    @Column(name = "remark", length = 50)
    private String remark;

    @Column(name = "fixflag", length = 1)
    private String fixflag;

    @Column(name = "inflag", length = 1)
    private String inflag;

    /* 출근 좌표 — 예전에는 화면이 보내는 좌표를 서버가 버리고 주소 문자열만 남겼다.
       그래서 대시보드 「일일 근태 위치」 지도를 만들 수가 없었다.
       사내 출퇴근(inflag='0')은 좌표를 저장하지 않는다. */
    @Column(name = "latitude", length = 30)
    private String latitude;

    @Column(name = "longitude", length = 30)
    private String longitude;

    // 중간보고 — 근무 중에 그 시각·위치를 남긴다. 하루 1건이고 다시 누르면 덮어쓴다
    @Column(name = "mid_time", length = 5)
    private String midTime;

    @Column(name = "mid_address", length = 100)
    private String midAddress;

    @Column(name = "mid_latitude", length = 30)
    private String midLatitude;

    @Column(name = "mid_longitude", length = 30)
    private String midLongitude;

    @Column(name = "mid_remark", length = 50)
    private String midRemark;

    /* 퇴근 위치·비고 — address/remark 는 출근 몫이다.
       한 칸을 같이 쓰면 퇴근을 누를 때 출근 때 찍힌 위치가 덮인다 */
    @Column(name = "out_address", length = 100)
    private String outAddress;

    @Column(name = "out_latitude", length = 30)
    private String outLatitude;

    @Column(name = "out_longitude", length = 30)
    private String outLongitude;

    @Column(name = "out_remark", length = 50)
    private String outRemark;

    @Column(name = "address")
    private String address;
}
